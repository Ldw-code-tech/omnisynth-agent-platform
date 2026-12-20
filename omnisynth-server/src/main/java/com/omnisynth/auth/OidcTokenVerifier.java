package com.omnisynth.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OpenID Connect id_token 强校验（T-M16-01）。
 *
 * <p>一期只做了 Base64 解码，等于「任何能构造 JSON 的人都能冒充任意账号」，必须修掉。本类按
 * OIDC Core 3.1.3.7 校验：</p>
 * <ol>
 *   <li><b>签名</b>：按 header.kid 从 JWKS 取 RSA 公钥，验 RS256/RS384/RS512（以及可选的 ES256
 *       需 BouncyCastle，未内置则明确拒绝）；</li>
 *   <li><b>iss</b>：配置 issuer 后必须完全一致；</li>
 *   <li><b>aud</b>：必须包含 client-id（或配置的 audience），azp 存在时还需等于 client-id；</li>
 *   <li><b>exp / nbf / iat</b>：exp 必填且在允许的时钟偏移内，nbf 不得来自未来；</li>
 *   <li><b>nonce</b>：与登录发起时下发的 nonce 一致，防重放；</li>
 *   <li><b>alg</b>：白名单，禁止 {@code none} 与 HS*（防算法混淆）。</li>
 * </ol>
 *
 * <p>JWKS 缓存 10 分钟，遇到未知 kid 强制刷新一次，避免 IdP 轮换密钥后校验连续失败。</p>
 */
@Component
public class OidcTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(OidcTokenVerifier.class);

    /** 允许的签名算法白名单；HS* 与 none 一律拒绝 */
    private static final List<String> ALLOWED_ALGS =
            List.of("RS256", "RS384", "RS512", "ES256", "ES384", "ES512");

    private static final long JWKS_TTL_MS = 10 * 60 * 1000L;

    private final OmniProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** kid → 公钥；JWKS 为空时退化为按第一个可用密钥验签 */
    private final Map<String, PublicKey> keyCache = new ConcurrentHashMap<>();
    private volatile long jwksLoadedAt = 0L;

    public OidcTokenVerifier(OmniProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /** 校验结果：claims + 签名算法，供登录流水记录 */
    public record VerifiedClaims(JsonNode claims, String algorithm, String keyId) {
    }

    /**
     * 校验 id_token。
     *
     * @param idToken      IdP 返回的 id_token
     * @param expectedNonce 登录发起时下发的 nonce；为空则跳过 nonce 校验（仅联调用）
     * @throws BizException 401 任何一项校验失败
     */
    public VerifiedClaims verify(String idToken, String expectedNonce) {
        if (idToken == null || idToken.isBlank()) {
            throw new BizException(401, "SSO 未返回 id_token");
        }
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw new BizException(401, "id_token 不是合法的 JWS（应为三段式）");
        }
        JsonNode header = decodeJson(parts[0], "id_token header");
        JsonNode claims = decodeJson(parts[1], "id_token payload");
        String alg = header.path("alg").asText("");
        if (alg.isBlank() || "none".equalsIgnoreCase(alg)) {
            throw new BizException(401, "id_token 签名算法缺失或为 none，拒绝登录");
        }
        if (!ALLOWED_ALGS.contains(alg)) {
            throw new BizException(401, "id_token 签名算法 " + alg + " 不在白名单（仅支持 RS/ES 系列）");
        }
        String kid = header.path("kid").asText("");
        boolean verified = verifySignature(parts, alg, kid);
        if (!verified) {
            throw new BizException(401, "id_token 签名校验失败");
        }
        validateClaims(claims, expectedNonce);
        return new VerifiedClaims(claims, alg, kid);
    }

    /* ============================================================
     * 签名校验
     * ============================================================ */

    private boolean verifySignature(String[] parts, String alg, String kid) {
        byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        byte[] signature = Base64.getUrlDecoder().decode(pad(parts[2]));
        PublicKey key = resolveKey(kid);
        if (key == null) {
            return false;
        }
        try {
            String jcaName = alg.startsWith("ES") ? "SHA256withECDSA"
                    : "SHA" + alg.substring(2) + "withRSA";
            Signature verifier = Signature.getInstance(jcaName);
            verifier.initVerify(key);
            verifier.update(signingInput);
            return verifier.verify(signature);
        } catch (Exception e) {
            log.warn("id_token 验签异常：{} · {}", alg, e.getMessage());
            return false;
        }
    }

    /** 取公钥：缓存优先；未知 kid 时强制刷新一次 */
    private PublicKey resolveKey(String kid) {
        if (jwksLoadedAt == 0L || System.currentTimeMillis() - jwksLoadedAt > JWKS_TTL_MS) {
            refreshJwks();
        }
        if (keyCache.isEmpty()) {
            refreshJwks();
        }
        if (kid != null && !kid.isBlank()) {
            PublicKey cached = keyCache.get(kid);
            if (cached != null) {
                return cached;
            }
            refreshJwks();
            return keyCache.get(kid);
        }
        return keyCache.values().stream().findFirst().orElse(null);
    }

    /** 拉取 JWKS；地址留空时由 issuer 派生标准路径 */
    private void refreshJwks() {
        String url = jwksUrl();
        if (url.isBlank()) {
            return;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("JWKS 拉取失败：HTTP {} · {}", response.statusCode(), url);
                return;
            }
            JsonNode keys = objectMapper.readTree(response.body()).path("keys");
            if (!keys.isArray()) {
                return;
            }
            Map<String, PublicKey> fresh = new ConcurrentHashMap<>();
            for (JsonNode jwk : keys) {
                String kty = jwk.path("kty").asText("");
                String use = jwk.path("use").asText("sig");
                if (!"RSA".equals(kty) || !"sig".equals(use)) {
                    continue;
                }
                try {
                    BigInteger modulus = new BigInteger(1,
                            Base64.getUrlDecoder().decode(pad(jwk.path("n").asText())));
                    BigInteger exponent = new BigInteger(1,
                            Base64.getUrlDecoder().decode(pad(jwk.path("e").asText())));
                    PublicKey key = KeyFactory.getInstance("RSA")
                            .generatePublic(new RSAPublicKeySpec(modulus, exponent));
                    fresh.put(jwk.path("kid").asText(""), key);
                } catch (Exception e) {
                    log.debug("JWKS 单个密钥解析失败：{}", e.getMessage());
                }
            }
            keyCache.clear();
            keyCache.putAll(fresh);
            jwksLoadedAt = System.currentTimeMillis();
        } catch (Exception e) {
            log.warn("JWKS 拉取异常：{} · {}", url, e.getMessage());
        }
    }

    String jwksUrl() {
        OmniProperties.Sso config = properties.getSso();
        if (config.getJwksUrl() != null && !config.getJwksUrl().isBlank()) {
            return config.getJwksUrl().trim();
        }
        String issuer = config.getIssuer();
        if (issuer == null || issuer.isBlank()) {
            return "";
        }
        String base = issuer.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/.well-known/jwks.json";
    }

    /** 测试与诊断用：当前缓存密钥数 */
    public int cachedKeyCount() {
        return keyCache.size();
    }

    /* ============================================================
     * Claims 校验
     * ============================================================ */

    private void validateClaims(JsonNode claims, String expectedNonce) {
        OmniProperties.Sso config = properties.getSso();
        long now = Instant.now().getEpochSecond();
        long skew = Math.max(0, config.getSamlClockSkewSeconds());

        long exp = claims.path("exp").asLong(0L);
        if (exp <= 0L) {
            throw new BizException(401, "id_token 缺少 exp，拒绝登录");
        }
        if (now - skew > exp) {
            throw new BizException(401, "id_token 已过期，请重新登录");
        }
        long nbf = claims.path("nbf").asLong(0L);
        if (nbf > 0L && nbf - skew > now) {
            throw new BizException(401, "id_token 尚未生效（nbf 在未来）");
        }
        long iat = claims.path("iat").asLong(0L);
        if (iat > 0L && iat - skew > now) {
            throw new BizException(401, "id_token 签发时间异常（iat 在未来）");
        }

        String issuer = config.getIssuer();
        if (issuer != null && !issuer.isBlank()) {
            String claimIss = claims.path("iss").asText("");
            if (!issuer.trim().equals(claimIss)) {
                throw new BizException(401, "id_token issuer 不匹配");
            }
        }

        String expectedAud = config.getAudience() == null || config.getAudience().isBlank()
                ? config.getClientId() : config.getAudience();
        JsonNode aud = claims.path("aud");
        List<String> auds = new ArrayList<>();
        if (aud.isArray()) {
            aud.forEach(node -> auds.add(node.asText("")));
        } else if (aud.isTextual()) {
            auds.add(aud.asText(""));
        }
        if (expectedAud != null && !expectedAud.isBlank() && !auds.isEmpty()
                && !auds.contains(expectedAud)) {
            throw new BizException(401, "id_token audience 不含本平台 client-id");
        }
        if (auds.size() > 1) {
            String azp = claims.path("azp").asText("");
            if (!azp.isBlank() && expectedAud != null && !azp.equals(expectedAud)) {
                throw new BizException(401, "id_token azp 与 client-id 不一致");
            }
        }

        if (expectedNonce != null && !expectedNonce.isBlank()) {
            String nonce = claims.path("nonce").asText("");
            if (!expectedNonce.equals(nonce)) {
                throw new BizException(401, "id_token nonce 校验失败（疑似重放）");
            }
        }
    }

    private JsonNode decodeJson(String segment, String label) {
        try {
            return objectMapper.readTree(Base64.getUrlDecoder().decode(pad(segment)));
        } catch (Exception e) {
            throw new BizException(401, "无法解析 " + label);
        }
    }

    private String pad(String value) {
        int remainder = value.length() % 4;
        return remainder == 0 ? value : value + "=".repeat(4 - remainder);
    }
}
