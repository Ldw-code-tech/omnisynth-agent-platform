package com.omnisynth.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.omnisynth.config.OmniProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 鉴权拦截器单元测试。
 *
 * <p>重点覆盖「公开接口清单」：SecurityConfig 的 permitted 路径必须与
 * AuthInterceptor 的白名单同步，否则生产态下会出现「安全框架放行、拦截器仍 401」
 * 的情况（OpenAPI 规范下载曾因此不可匿名获取）。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthInterceptorTest {

    @Mock
    private JwtService jwtService;
    @Mock
    private TokenStore tokenStore;

    private OmniProperties properties;
    private AuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        properties = new OmniProperties();
        properties.getAuth().setEnabled(true);
        interceptor = new AuthInterceptor(properties, jwtService, tokenStore, new ObjectMapper());
        when(tokenStore.isRevoked(any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        com.omnisynth.common.ActorContext.clear();
    }

    @Test
    void openApiSpecIsPublicInProduction() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/openapi/spec");

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void openApiSpecPostStillRequiresToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/openapi/spec");

        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void businessApiWithoutTokenIsUnauthorized() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/connectors");

        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void businessApiWithValidTokenPasses() throws Exception {
        when(jwtService.parse("tk")).thenReturn(Optional.of(
                new JwtService.Session("u1", "刘东", "admin", "t-1", null, "j1")));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/connectors");
        request.addHeader("Authorization", "Bearer tk");

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
        assertEquals("刘东", com.omnisynth.common.ActorContext.get());
    }

    @Test
    void revokedTokenIsRejected() throws Exception {
        when(jwtService.parse("tk")).thenReturn(Optional.of(
                new JwtService.Session("u1", "刘东", "admin", "t-1", null, "j1")));
        when(tokenStore.isRevoked("j1")).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/connectors");
        request.addHeader("Authorization", "Bearer tk");

        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }
}
