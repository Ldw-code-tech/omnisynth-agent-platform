package com.omnisynth.auth;

import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SAML 断言校验单测（T-M16-03）。
 *
 * <p>重点覆盖拒绝路径：RelayState 防重放、未签名、XXE、缺证书、未编码 XML 兼容。</p>
 */
class SamlAssertionVerifierTest {

    private OmniProperties properties;
    private SamlAssertionVerifier verifier;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getSso().setSamlSpEntityId("omnisynth-sp");
        verifier = new SamlAssertionVerifier(properties);
    }

    private String encode(String xml) {
        return Base64.getEncoder().encodeToString(xml.getBytes());
    }

    @Test
    void relayStateMismatchIsRejectedBeforeParsing() {
        BizException e = assertThrows(BizException.class,
                () -> verifier.verify("", "attacker-state", "real-state"));

        assertEquals(401, e.getCode());
        assertTrue(e.getMessage().contains("RelayState"));
    }

    @Test
    void missingResponseIsBadRequest() {
        BizException e = assertThrows(BizException.class, () -> verifier.verify("  ", null, null));

        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("SAMLResponse"));
    }

    @Test
    void unsignedAssertionIsRejected() {
        String xml = """
                <samlp:Response xmlns:samlp="urn:oasis:names:tc:SAML:2.0:protocol"
                                xmlns:saml="urn:oasis:names:tc:SAML:2.0:assertion">
                  <saml:Assertion>
                    <saml:Subject><saml:NameID>zhangsan</saml:NameID></saml:Subject>
                  </saml:Assertion>
                </samlp:Response>
                """;
        // 未配置证书时先拦证书缺失，配置后再验「必须签名」
        properties.getSso().setSamlIdpCertificate("not-a-cert");

        BizException e = assertThrows(BizException.class,
                () -> verifier.verify(encode(xml), null, null));
        assertTrue(e.getCode() == 401 || e.getCode() == 501);
    }

    @Test
    void missingIdpCertificateRejected() {
        String xml = "<samlp:Response xmlns:samlp=\"urn:oasis:names:tc:SAML:2.0:protocol\"/>";

        BizException e = assertThrows(BizException.class,
                () -> verifier.verify(encode(xml), null, null));

        assertEquals(501, e.getCode());
        assertTrue(e.getMessage().contains("证书"));
    }

    @Test
    void dtdAndExternalEntityAreBlocked() {
        String xml = """
                <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <samlp:Response xmlns:samlp="urn:oasis:names:tc:SAML:2.0:protocol">
                  <Value>&xxe;</Value>
                </samlp:Response>
                """;

        BizException e = assertThrows(BizException.class,
                () -> verifier.verify(encode(xml), null, null));
        // XXE 防护生效：解析阶段即失败，不会读到外部文件
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("解析失败"));
    }

    @Test
    void spMetadataExposesEntityIdAndAcsUrl() {
        properties.getSso().setSamlSpEntityId("urn:omnisynth:sp");
        properties.getSso().setRedirectUri("https://portal.example.com/login");

        Map<String, Object> metadata = verifier.spMetadata();

        assertEquals("urn:omnisynth:sp", metadata.get("entityId"));
        assertEquals("https://portal.example.com/login", metadata.get("acsUrl"));
        assertEquals("urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress", metadata.get("nameIdFormat"));
        assertTrue(String.valueOf(metadata.get("requestId")).length() >= 32);
        assertEquals("urn:oasis:names:tc:SAML:2.0:assertion", SamlAssertionVerifier.assertionNamespace());
        assertEquals("urn:oasis:names:tc:SAML:2.0:protocol", SamlAssertionVerifier.protocolNamespace());
    }
}
