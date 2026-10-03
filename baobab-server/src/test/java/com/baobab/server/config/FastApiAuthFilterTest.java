package com.baobab.server.config;

import com.baobab.core.security.BaobabSecurityService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FastApiAuthFilterTest {
    @Test
    void loginIsAnonymousWithAServletContextPathAndStaleAuthorization() throws Exception {
        var service = mock(BaobabSecurityService.class);
        var request = new MockHttpServletRequest("POST", "/business/api/auth/login");
        request.setContextPath("/business");
        request.addHeader("Authorization", "Bearer expired-session");
        request.addHeader("X-Baobab-Actor", "developer@baobab.local");
        FilterChain chain = mock(FilterChain.class);
        var response = new MockHttpServletResponse();
        new BaobabSecurityConfiguration.FastApiAuthFilter(service, true).doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(service);
    }
    @Test
    void actorHeaderDoesNotAuthenticateOutsideDevelopmentMode() throws Exception {
        BaobabSecurityService service = mock(BaobabSecurityService.class);
        var request = new MockHttpServletRequest("GET", "/api/document/Project");
        request.addHeader("X-Baobab-Actor", "developer@baobab.local");
        var response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        new BaobabSecurityConfiguration.FastApiAuthFilter(service).doFilter(request, response, chain);
        verifyNoInteractions(service);
    }

    @Test
    void malformedOrUnsupportedCredentialsNeverFallBackToDevelopmentActor() throws Exception {
        for (String authorization : new String[]{"Basic !!!", "Bearer not-supported", "Basic YTo="}) {
            BaobabSecurityService service = mock(BaobabSecurityService.class);
            var request = new MockHttpServletRequest("GET", "/api/document/Project");
            request.addHeader("Authorization", authorization);
            request.addHeader("X-Baobab-Actor", "developer@baobab.local");
            var response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);
            new BaobabSecurityConfiguration.FastApiAuthFilter(service, true).doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(401);
            verifyNoInteractions(service, chain);
        }
    }

    @Test
    void partialClientCredentialsAreRejected() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/document/Project");
        request.addHeader("X-Baobab-Client-Id", "only-id");
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        new BaobabSecurityConfiguration.FastApiAuthFilter(mock(BaobabSecurityService.class), true)
                .doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(401);
        verifyNoInteractions(chain);
    }
}
