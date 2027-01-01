package com.baobab.server.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.cache.BaobabCached;
import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/** @BaobabCached methods run once per key, keep generic results, keep people apart and pass errors through. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
@Import(CachedMethodsIntegrationTest.Beans.class)
class CachedMethodsIntegrationTest {

    record Rate(String pair, double buy) {}

    static class Rates {
        final AtomicInteger calls = new AtomicInteger();

        public AtomicInteger calls() {
            return calls;
        }

        @BaobabCached(name = "test.rates", ttl = 60)
        public List<Rate> rates(String from, String to) {
            calls.incrementAndGet();
            return List.of(new Rate(from + "-" + to, 25.5), new Rate(to + "-" + from, 0.04));
        }

        @BaobabCached(name = "test.mine", ttl = 60, scope = BaobabCached.Scope.USER)
        public String mine() {
            calls.incrementAndGet();
            return "for " + TenantContext.current().map(execution -> execution.userId()).orElse("nobody");
        }

        @BaobabCached(name = "test.failing", ttl = 60)
        public String failing() throws IOException {
            throw new IOException("bank offline");
        }

        @PreAuthorize("hasAuthority('Rates Reader')")
        @BaobabCached(name = "test.guarded", ttl = 60)
        public String guarded() {
            calls.incrementAndGet();
            return "secret rates";
        }

        @BaobabCached(name = "test.nothing", ttl = 60)
        public void nothing() {
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        Rates cachedRates() {
            return new Rates();
        }
    }

    @Autowired Rates rates;
    @Autowired BaobabSharedCaches caches;

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void aMarkedMethodRunsOncePerKeyAndKeepsItsGenericResult() {
        TenantContext.setCurrent(TenantContext.system("default"));
        caches.named("test.rates").clear();
        rates.calls().set(0);
        List<Rate> first = rates.rates("USD", "ZWG");
        List<Rate> second = rates.rates("USD", "ZWG");
        assertThat(rates.calls().get()).isEqualTo(1);
        assertThat(second).isEqualTo(first);
        assertThat(second.get(0)).isInstanceOf(Rate.class).extracting(Rate::buy).isEqualTo(25.5);
        rates.rates("ZAR", "ZWG");
        assertThat(rates.calls().get()).as("other arguments, another entry").isEqualTo(2);

        assertThat(caches.named("test.rates").evict(BaobabCached.Key.of("USD", "ZWG"))).isTrue();
        rates.rates("USD", "ZWG");
        assertThat(rates.calls().get()).isEqualTo(3);
    }

    @Test
    void userScopeKeepsPeopleApartAndErrorsPassThrough() {
        rates.calls().set(0);
        TenantContext.setCurrent(new TenantExecution("default", "tendai@example.org", Set.of(), false));
        caches.named("test.mine").perUser().clear();
        assertThat(rates.mine()).isEqualTo("for tendai@example.org");
        assertThat(rates.mine()).isEqualTo("for tendai@example.org");
        TenantContext.setCurrent(new TenantExecution("default", "rudo@example.org", Set.of(), false));
        caches.named("test.mine").perUser().clear();
        assertThat(rates.mine()).isEqualTo("for rudo@example.org");
        assertThat(rates.calls().get()).isEqualTo(2);

        assertThatThrownBy(() -> rates.failing()).isInstanceOf(IOException.class).hasMessage("bank offline");
        assertThatThrownBy(() -> rates.nothing()).isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("returns nothing");
    }

    @Test
    void aCachedAnswerNeverSkipsTheMethodsOwnChecks() {
        TenantContext.setCurrent(TenantContext.system("default"));
        caches.named("test.guarded").clear();
        var context = SecurityContextHolder.getContext();
        try {
            context.setAuthentication(new TestingAuthenticationToken("reader", "x", "Rates Reader"));
            assertThat(rates.guarded()).isEqualTo("secret rates");
            context.setAuthentication(new TestingAuthenticationToken("other", "x", "Clerk"));
            assertThatThrownBy(() -> rates.guarded()).as("the answer is cached, but this caller is refused before it")
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
