package com.baobab.server.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.exception.BaobabLimitReachedException;
import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.limit.BaobabRateLimit;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.MemorySharedStore;
import java.lang.reflect.Method;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

class HeavyRequestLimitTest {

    @AfterEach
    void leave() {
        TenantContext.clear();
    }

    static class Quotes {
        @BaobabRateLimit(max = 2, seconds = 60)
        public String quote() {
            return "ok";
        }
    }

    @Test
    void eachPersonHasTheirOwnHeavyRequestAllowanceAndTheAnswerSaysWhatIsLeft() throws Exception {
        HeavyRequestLimit limit = new HeavyRequestLimit(new BaobabLimits(new MemorySharedStore(1000)), 3);
        as("default", "a@example.org");
        for (int i = 0; i < 3; i++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertThat(limit.preHandle(post("/api/ai/chat"), response, new Object())).isTrue();
            assertThat(response.getHeader("RateLimit-Remaining")).isEqualTo(Integer.toString(2 - i));
            assertThat(response.getHeader("RateLimit-Limit")).isEqualTo("3");
        }
        MockHttpServletResponse refused = new MockHttpServletResponse();
        assertThat(limit.preHandle(post("/api/imports/IMP-1/start"), refused, new Object())).isFalse();
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isNotBlank();
        assertThat(refused.getContentAsString()).contains("BB-19");
        assertThat(limit.preHandle(post("/api/document/Task"), new MockHttpServletResponse(), new Object()))
                .as("ordinary saves are not counted").isTrue();

        as("default", "b@example.org");
        assertThat(limit.preHandle(post("/api/ai/chat"), new MockHttpServletResponse(), new Object())).isTrue();
        as("other", "a@example.org");
        assertThat(limit.preHandle(post("/api/ai/chat"), new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void anAnnotatedRestMethodHasItsOwnLimit() throws Exception {
        HeavyRequestLimit limit = new HeavyRequestLimit(new BaobabLimits(new MemorySharedStore(1000)), 30);
        Method quote = Quotes.class.getMethod("quote");
        HandlerMethod handler = new HandlerMethod(new Quotes(), quote);
        as("default", "a@example.org");
        MockHttpServletResponse first = new MockHttpServletResponse();
        assertThat(limit.preHandle(get("/api/quotes"), first, handler)).isTrue();
        assertThat(first.getHeader("RateLimit-Remaining")).isEqualTo("1");
        assertThat(limit.preHandle(get("/api/quotes"), new MockHttpServletResponse(), handler)).isTrue();
        MockHttpServletResponse third = new MockHttpServletResponse();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> limit.preHandle(get("/api/quotes"), third, handler))
                .isInstanceOf(BaobabLimitReachedException.class);
        assertThat(third.getHeader("RateLimit-Remaining")).isEqualTo("0");

        TenantContext.setCurrent(TenantContext.system("default"));
        assertThat(limit.preHandle(get("/api/quotes"), new MockHttpServletResponse(), handler)).as("the framework is never limited").isTrue();
    }

    private static void as(String tenant, String user) {
        TenantContext.setCurrent(new TenantExecution(tenant, user, Set.of(), false));
    }

    private static MockHttpServletRequest post(String path) {
        return new MockHttpServletRequest("POST", path);
    }

    private static MockHttpServletRequest get(String path) {
        return new MockHttpServletRequest("GET", path);
    }
}
