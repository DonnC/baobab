package com.baobab.server.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import java.time.Clock;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoginRateLimitFilterTest {
    @Test void sourceLimitCannotBeBypassedByForwardedHeadersOrContextPrefix() throws Exception {
        var filter = new LoginRateLimitFilter(new LoginRateLimiter(Clock.systemUTC(), 10, 1, 60, null), request -> request.getRequestURI().endsWith("/api/auth/login"));
        var chain = mock(jakarta.servlet.FilterChain.class);
        for (int i = 0; i < 2; i++) {
            var request = new MockHttpServletRequest("POST", "/business/api/auth/login");
            request.setContextPath("/business"); request.setRemoteAddr("192.0.2.10");
            request.addHeader("X-Forwarded-For", "192.0.2." + (i + 20));
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(i == 0 ? 200 : 429);
            if (i == 1) assertThat(response.getHeader("Retry-After")).isNotBlank();
        }
        verify(chain, times(1)).doFilter(any(), any());
    }
    @Test void storageOutageFailsClosedWithoutLeakingDetails() throws Exception {
        var limits = mock(LoginRateLimiter.class);
        when(limits.address(any())).thenThrow(new IllegalStateException("password=secret database unavailable"));
        var response = new MockHttpServletResponse();
        var chain = mock(jakarta.servlet.FilterChain.class);
        new LoginRateLimitFilter(limits, request -> request.getRequestURI().endsWith("/api/auth/login")).doFilter(new MockHttpServletRequest("POST", "/api/auth/login"), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).doesNotContain("secret");
        verifyNoInteractions(chain);
    }
}
