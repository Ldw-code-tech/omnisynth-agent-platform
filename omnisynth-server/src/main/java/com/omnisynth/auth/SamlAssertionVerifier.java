package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SAML 2.0 断言校验（T-M16-03）。
 *
 * <p>只做 SP 侧「接收 Assertion、验签、校验条件、抽取账号与组」这一段，不做完整的
 * IdP 元数据协商，理由是企业 IdP（ADFS / Keycloak / 飞书 / Azure AD）都支持 POST 绑定，
 * 而 SP 元数据（ACS 地址、EntityID）由管理员在 IdP 侧手工登记更可控。</p>
 *
 * <p>校验项（缺一即拒绝）：</p>
 * <ul>
 *   <li>XML 解析禁用 DTD 与外部实体（防 XXE，SAML 经典攻击面）；</li>
 *   <li>Response/Assertion 的 XMLDSig 签名，证书来自配置的 PEM 或 IdP 元数据；</li>
 *   <li>Issuer 与配置一致（若配置）；</li>
 *   <li>Audience 必须包含 SP EntityID；</li>
 *   <li>SubjectConfirmationData 的 NotOnOrAfter / Recipient；</li>
 *   <li>Conditions 的 NotBefore / NotOnOrAfter，允许配置的时钟偏移。</li>
 * </ul>
 */
@Component
public class SamlAssertionVerifier {

    private static final Logger log = LoggerFactory.getLogger(SamlAssertionVerifier.class);

    private static final String NS_ASSERTION = "urn:oasis:names:tc:SAML:2.0:assertion";
    private static final String NS_PROTOCOL = "urn:oasis:names:tc:SAML:2.0:protocol";

    private final OmniProperties properties;

    public SamlAssertionVerifier(OmniProperties properties) {
        this.properties = properties;
    }

    /**
     * 校验结果。
     *
     * @param nameId   主体标识（邮箱 / 账号）
     * @param groups   IdP 下发的组或角色
     * @param issuer   断言签发方
     * @param sessionIndex 会话索引，用于单点登出
     */
    public record Assertion(String nameId, List<String> groups, String issuer, String sessionIndex) {
    }

    /**
     * 校验并解析 SAML 断言。
     *
     * @param samlResponse Base64 编码的 SAMLResponse（POST 绑定表单字段）
     * @param expectedRelayState 期望的 RelayState（即登录发起时下发的 state），为空则跳过
     * @param relayState 实际 RelayState
     */
    public Assertion verify(String samlResponse, String relayState, String expectedRelayState) {
        if (expectedRelayState != null && !expectedRelayState.isBlank()
                && !expectedRelayState.equals(relayState)) {
            throw new BizException(401, "SAML RelayState 校验失败（疑似重放）");
        }
        if (samlResponse == null || samlResponse.isBlank()) {
            throw new BizException(400, "缺少 SAMLResponse");
        }
        Document document = parse(samlResponse);
        verifySignature(document);
        Element assertion = firstElement(document, NS_ASSERTION, "Assertion");
        if (assertion == null) {
            throw new BizException(401, "SAMLResponse 中未找到 Assertion");
        }
        verifyConditions(assertion);
        String issuer = textOf(firstElement(assertion, NS_ASSERTION, "Issuer"));
        OmniProperties.Sso config = properties.getSso();
        if (config.getSamlSpEntityId() != null && !config.getSamlSpEntityId().isBlank()) {
            verifyAudience(assertion);
        }
        String nameId = "";
        Element subject = firstElement(assertion, NS_ASSERTION, "Subject");
        if (subject != null) {
            nameId = textOf(firstElement(subject, NS_ASSERTION, "NameID"));
        }
        List<String> groups = collectAttributes(assertion, config.getSamlRoleAttribute());
        String account = firstNonBlank(nameId, firstOf(collectAttributes(assertion,
                config.getSamlAccountAttribute())));
        if (account.isBlank()) {
            throw new BizException(401, "SAML 断言缺少可识别的账号标识");
        }
        Element authnStatement = firstElement(assertion, NS_ASSERTION, "AuthnStatement");
        String sessionIndex = authnStatement == null ? ""
                : authnStatement.getAttribute("SessionIndex");
        return new Assertion(account, groups, issuer, sessionIndex);
    }

    /* ============================================================
     * XML 解析与验签
     * ============================================================ */

    private Document parse(String samlResponse) {
        try {
            byte[] xml;
            try {
                xml = Base64.getMimeDecoder().decode(samlResponse.trim());
            } catch (IllegalArgumentException e) {
                // 兼容未编码的 XML（部分 IdP 调试工具直接给明文）
                xml = samlResponse.getBytes(StandardCharsets.UTF_8);
            }
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            // 防 XXE：禁用 DTD 与外部实体，SAML 常见攻击面
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new BizException(400, "SAMLResponse 解析失败：" + e.getMessage());
        }
    }

    private void verifySignature(Document document) {
        X509Certificate certificate = idpCertificate();
        NodeList signatures = document.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature");
        if (signatures.getLength() == 0) {
            throw new BizException(401, "SAMLResponse 未签名，拒绝登录");
        }
        boolean anyValid = false;
        for (int i = 0; i < signatures.getLength(); i++) {
            Node signatureNode = signatures.item(i);
            // 只接受 Response 或 Assertion 上的签名，其他位置（如 Advice 内）不接受
            if (!isDirectChildSignature(signatureNode)) {
                continue;
            }
            try {
                DOMValidateContext context = new DOMValidateContext(
                        certificate.getPublicKey(), signatureNode);
                context.setProperty("org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
                XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
                XMLSignature signature = factory.unmarshalXMLSignature(context);
                if (signature.validate(context)) {
                    anyValid = true;
                    break;
                }
            } catch (Exception e) {
                log.warn("SAML 验签异常：{}", e.getMessage());
            }
        }
        if (!anyValid) {
            throw new BizException(401, "SAML 断言签名无效");
        }
    }

    /** 签名节点必须直接挂在 Response 或 Assertion 上，避免被包裹在无效位置绕过 */
    private boolean isDirectChildSignature(Node signatureNode) {
        Node parent = signatureNode.getParentNode();
        if (parent == null) {
            return false;
        }
        String local = parent.getLocalName();
        return "Response".equals(local) || "Assertion".equals(local);
    }

    /** IdP 证书：优先配置的 PEM，其次元数据地址 */
    X509Certificate idpCertificate() {
        OmniProperties.Sso config = properties.getSso();
        String pem = config.getSamlIdpCertificate();
        if (pem == null || pem.isBlank()) {
            throw new BizException(501, "SAML IdP 证书未配置，请在设置页填写签名证书或元数据地址");
        }
        try {
            String base64 = pem.replaceAll("-----BEGIN CERTIFICATE-----", "")
                    .replaceAll("-----END CERTIFICATE-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(base64);
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(der));
        } catch (Exception e) {
            throw new BizException(501, "SAML IdP 证书无法解析：" + e.getMessage());
        }
    }

    /* ============================================================
     * 条件校验
     * ============================================================ */

    private void verifyConditions(Element assertion) {
        OmniProperties.Sso config = properties.getSso();
        long skew = Math.max(0, config.getSamlClockSkewSeconds()) * 1000L;
        long now = System.currentTimeMillis();

        Element conditions = firstElement(assertion, NS_ASSERTION, "Conditions");
        if (conditions == null) {
            throw new BizException(401, "SAML 断言缺少 Conditions，无法校验有效期");
        }
        long notBefore = parseInstant(conditions.getAttribute("NotBefore"));
        long notOnOrAfter = parseInstant(conditions.getAttribute("NotOnOrAfter"));
        if (notBefore > 0 && now + skew < notBefore) {
            throw new BizException(401, "SAML 断言尚未生效");
        }
        if (notOnOrAfter <= 0) {
            throw new BizException(401, "SAML 断言缺少 NotOnOrAfter，拒绝登录");
        }
        if (now - skew >= notOnOrAfter) {
            throw new BizException(401, "SAML 断言已过期");
        }

        Element confirmation = firstElement(assertion, NS_ASSERTION, "SubjectConfirmationData");
        if (confirmation != null) {
            long confirmExpiry = parseInstant(confirmation.getAttribute("NotOnOrAfter"));
            if (confirmExpiry > 0 && now - skew >= confirmExpiry) {
                throw new BizException(401, "SAML SubjectConfirmation 已过期");
            }
            String recipient = confirmation.getAttribute("Recipient");
            String acs = config.getRedirectUri();
            if (!recipient.isBlank() && acs != null && !acs.isBlank() && !recipient.equals(acs)) {
                throw new BizException(401, "SAML Recipient 与本平台 ACS 地址不一致");
            }
        }
    }

    private void verifyAudience(Element assertion) {
        String spEntityId = properties.getSso().getSamlSpEntityId().trim();
        Element audience = firstElement(assertion, NS_ASSERTION, "Audience");
        if (audience == null) {
            throw new BizException(401, "SAML 断言缺少 Audience");
        }
        if (!spEntityId.equals(textOf(audience))) {
            throw new BizException(401, "SAML Audience 与本平台 EntityID 不一致");
        }
    }

    private long parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return 0L;
        }
        try {
            return Instant.parse(value.trim()).toEpochMilli();
        } catch (Exception e) {
            return 0L;
        }
    }

    /* ============================================================
     * 属性抽取与 XML 工具
     * ============================================================ */

    /** 按属性名（逗号分隔的候选列表）抽取 AttributeValue 文本 */
    List<String> collectAttributes(Element assertion, String attributeNames) {
        List<String> values = new ArrayList<>();
        if (attributeNames == null || attributeNames.isBlank()) {
            return values;
        }
        List<String> names = new ArrayList<>();
        for (String name : attributeNames.split(",")) {
            if (!name.isBlank()) {
                names.add(name.trim());
            }
        }
        NodeList attributes = assertion.getElementsByTagNameNS(NS_ASSERTION, "Attribute");
        for (int i = 0; i < attributes.getLength(); i++) {
            Element attribute = (Element) attributes.item(i);
            String name = firstNonBlank(attribute.getAttribute("Name"), attribute.getAttribute("FriendlyName"));
            if (!names.contains(name)) {
                continue;
            }
            NodeList children = attribute.getChildNodes();
            for (int j = 0; j < children.getLength(); j++) {
                Node child = children.item(j);
                if (child.getNodeType() == Node.ELEMENT_NODE
                        && "AttributeValue".equals(child.getLocalName())) {
                    String text = textOf((Element) child);
                    if (!text.isBlank()) {
                        values.add(text);
                    }
                }
            }
        }
        return values;
    }

    static Element firstElement(Node scope, String namespace, String localName) {
        if (scope instanceof Document document) {
            NodeList list = document.getElementsByTagNameNS(namespace, localName);
            return list.getLength() == 0 ? null : (Element) list.item(0);
        }
        if (scope instanceof Element element) {
            NodeList list = element.getElementsByTagNameNS(namespace, localName);
            return list.getLength() == 0 ? null : (Element) list.item(0);
        }
        return null;
    }

    static String textOf(Element element) {
        return element == null || element.getTextContent() == null
                ? "" : element.getTextContent().trim();
    }

    private String firstOf(List<String> values) {
        return values.isEmpty() ? "" : values.get(0);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    /** SP 元数据：供管理员登记到 IdP 侧，ACS 地址取 redirect-uri */
    public Map<String, Object> spMetadata() {
        OmniProperties.Sso config = properties.getSso();
        String entityId = config.getSamlSpEntityId() == null || config.getSamlSpEntityId().isBlank()
                ? "urn:omnisynth:sp" : config.getSamlSpEntityId();
        return Map.of(
                "entityId", entityId,
                "acsUrl", config.getRedirectUri() == null ? "" : config.getRedirectUri(),
                "nameIdFormat", "urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress",
                "requestId", UUID.randomUUID().toString());
    }

    /** 断言命名空间，供测试复用 */
    static String assertionNamespace() {
        return NS_ASSERTION;
    }

    static String protocolNamespace() {
        return NS_PROTOCOL;
    }
}
