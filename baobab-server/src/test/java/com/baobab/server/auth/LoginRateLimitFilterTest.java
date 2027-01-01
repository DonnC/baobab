package com.baobab.server.auth;

import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.shared.MemorySharedStore;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import java.time.Clock;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoginRateLimitFilterTest {
    @Test void sourceLimitCannotBeBypassedByForwardedHeadersOrContextPrefix() throws Exception {
        var filter = new LoginRateLimitFilter(new LoginRateLimiter(10, 1, 60, limits()), request -> request.getRequestURI().endsWith("/api/auth/login"));
        var chain = mock(FilterChain.class);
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
        var chain = mock(FilterChain.class);
        new LoginRateLimitFilter(limits, request -> request.getRequestURI().endsWith("/api/auth/login")).doFilter(new MockHttpServletRequest("POST", "/api/auth/login"), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).doesNotContain("secret");
        verifyNoInteractions(chain);
    }
    @Test void guessingFromElsewhereDoesNotLockTheRealPersonOut() {
        var limits = new LoginRateLimiter(3, 100, 60, limits());
        for (int i = 0; i < 3; i++) assertThat(limits.signIn("default", "admin@example.org", "203.0.113.9").allowed()).isTrue();
        assertThat(limits.signIn("default", "admin@example.org", "203.0.113.9").allowed()).isFalse();
        // The real person, from their own address, still gets in.
        assertThat(limits.signIn("default", "admin@example.org", "192.0.2.5").allowed()).isTrue();
        // Guessing spread over many addresses still stops, at ten times the limit.
        int allowed = 0;
        for (int i = 0; i < 40; i++) if (limits.signIn("default", "admin@example.org", "198.51.100." + i).allowed()) allowed++;
        assertThat(allowed).isLessThan(30);
    }
    @Test void wrongSecretsAreLimitedPerAddressWhateverClientIdIsTyped() {
        var limits = new LoginRateLimiter(3, 100, 60, limits());
        for (int i = 0; i < 6; i++) limits.clientFailure("default", "203.0.113.9");
        assertThat(limits.clientBlocked("default", "203.0.113.9")).isTrue();
        assertThat(limits.clientBlocked("default", "192.0.2.5")).isFalse();
    }
    @Test void aFullTableNeverStopsNewcomersSigningIn() {
        var limits = new LoginRateLimiter(3, 100, 60, limits());
        for (int i = 0; i < 500; i++) limits.address("10.0." + (i / 250) + "." + (i % 250));
        assertThat(limits.signIn("default", "admin@example.org", "192.0.2.1").allowed()).isTrue();
        assertThat(limits.address("192.0.2.77").allowed()).isTrue();
    }
    @Test void otherPeoplesAttemptsNeverBlockAPasswordChange() {
        var limits = new LoginRateLimiter(3, 100, 60, limits());
        for (int i = 0; i < 20; i++) limits.verification("default", "victim@example.org");
        for (int i = 0; i < 20; i++) limits.account("default", "victim@example.org");
        assertThat(limits.passwordCheck("default", "victim@example.org").allowed()).isTrue();
    }
    private static BaobabLimits limits() {
        return new BaobabLimits(new MemorySharedStore(10_000));
    }
}
