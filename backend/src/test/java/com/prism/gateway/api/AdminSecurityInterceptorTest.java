package com.prism.gateway.api;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.AppUserEntity;
import com.prism.gateway.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminSecurityInterceptorTest {

    private static final String SECRET = "interceptor-test-secret-long-enough-0123456789";

    private JwtService jwt;
    private AdminSecurityInterceptor interceptor;
    private PrismSettings settings;

    @BeforeEach
    void setUp() {
        settings = mock(PrismSettings.class);
        when(settings.jwtSecret()).thenReturn(SECRET);
        when(settings.jwtTtlMinutes()).thenReturn(60L);
        when(settings.adminToken()).thenReturn("service-token");
        jwt = new JwtService(settings, JsonMapper.builder().build());
        interceptor = new AdminSecurityInterceptor(settings, jwt);
    }

    @Test
    void anAdminTokenPasses() throws Exception {
        assertThat(handle("Bearer " + jwt.issue(user("admin", "ADMIN")))).isTrue();
    }

    @Test
    void aUserTokenGets403() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request("Bearer " + jwt.issue(user("viewer", "USER"))), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("forbidden");
    }

    @Test
    void aBrokenTokenGets401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request("Bearer a.b.c"), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void noCredentialsGet401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request(null), response, null);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void theConfiguredServiceTokenStillWorks() throws Exception {
        MockHttpServletRequest request = request(null);
        request.addHeader("x-admin-token", "service-token");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    }

    @Test
    void theServiceTokenIsOffWhenNotConfigured() throws Exception {
        when(settings.adminToken()).thenReturn("");

        MockHttpServletRequest request = request(null);
        request.addHeader("x-admin-token", "");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("not configured");
    }

    @Test
    void aPreflightRequestPassesWithoutACredential() throws Exception {
        MockHttpServletRequest request = request(null);
        request.setMethod("OPTIONS");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    }

    private boolean handle(String authorization) throws Exception {
        return interceptor.preHandle(request(authorization), new MockHttpServletResponse(), null);
    }

    private static MockHttpServletRequest request(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/keys");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private static AppUserEntity user(String username, String role) {
        return new AppUserEntity(username, username, "pbkdf2$1$c2FsdA==$aGFzaA==", role, "prism-sk-test");
    }
}
