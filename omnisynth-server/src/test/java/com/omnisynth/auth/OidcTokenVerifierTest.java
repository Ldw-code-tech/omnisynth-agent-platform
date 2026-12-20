package com.omnisynth.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.common.BizException;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OIDC id_token 校验单测（T-M16-02）。
 *
 * <p>不覆盖签名成功路径（需要真实 RSA 密钥与 JWKS 服务），
 * 重点覆盖「拒绝不可信 token」的口径：算法白名单、none、结构与 claims 校验。</p>
 */
class OidcTokenVerifierTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private OmniProperties properties;
    private OidcTokenVerifier verifier;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getSso().setIssuer("https://idp.example.com");
        properties.getSso().setAudience("omnisynth-portal");
        properties.getSso().setJwksUrl("http://127.0.0.1:1/jwks.json");
        verifier = new OidcTokenVerifier(properties, objectMapper);
    }

    private String base64Url(String json) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private String token(String header, String payload) {
        return base64Url(header) + "." + base64Url(payload) + ".c2ln";
    }

    private String validPayload() throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "iss", "https://idp.example.com",
                "aud", "omnisynth-portal",
                "exp", Instant.now().plusSeconds(300).getEpochSecond(),
                "iat", Instant.now().getEpochSecond(),
                "sub", "u-1",
                "nonce", "n-1"));
    }

    @Test
    void rejectsMissingToken() {
        assertEquals(401, assertThrows(BizException.class, () -> verifier.verify("", null)).getCode());
    }

    @Test
    void rejectsMalformedToken() {
        BizException e = assertThrows(BizException.class, () -> verifier.verify("abc.def", null));
        assertEquals(401, e.getCode());
        assertTrue(e.getMessage().contains("三段式"));
    }

    @Test
    void rejectsNoneAlgorithm() throws Exception {
        String token = token("{\"alg\":\"none\",\"typ\":\"JWT\"}", validPayload());

        BizException e = assertThrows(BizException.class, () -> verifier.verify(token, null));
        assertEquals(401, e.getCode());
        assertTrue(e.getMessage().contains("none"));
    }

    @Test
    void rejectsAlgorithmOutsideWhitelist() throws Exception {
        String token = token("{\"alg\":\"HS256\"}", validPayload());

        BizException e = assertThrows(BizException.class, () -> verifier.verify(token, null));
        assertTrue(e.getMessage().contains("不在白名单"));
    }

    @Test
    void rejectsWhenJwksUnavailable() throws Exception {
        String token = token("{\"alg\":\"RS256\",\"kid\":\"k1\"}", validPayload());

        BizException e = assertThrows(BizException.class, () -> verifier.verify(token, null));
        assertTrue(e.getMessage().contains("签名校验失败"));
        // JWKS 拉不到时不能留下任何密钥缓存
        assertEquals(0, verifier.cachedKeyCount());
    }

    @Test
    void jwksUrlFallsBackToIssuerWellKnownPath() {
        properties.getSso().setJwksUrl("");
        properties.getSso().setIssuer("https://idp.example.com/");

        assertEquals("https://idp.example.com/.well-known/jwks.json", verifier.jwksUrl());
    }
}
