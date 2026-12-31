package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Baobab.redis(app) against a real Redis (BAOBAB_REDIS_TEST_URL), and its refusals without one. */
class ScopedRedisTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void withoutRedisEveryCallSaysWhatIsMissing() {
        var redis = new ScopedRedis(null, "baobab:", "loan", null, ScopedRedis.scriptCache());
        assertThat(redis.available()).isFalse();
        assertThat(redis.inWorkspace("alpha").key("totals")).isEqualTo("baobab:alpha:app:loan:totals");
        assertThatThrownBy(() -> redis.command("GET", "totals")).isInstanceOf(BaobabConfigurationException.class)
                .hasMessageContaining("BAOBAB_REDIS_URL");
        assertThatThrownBy(() -> redis.command("FLUSHDB", "x")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> redis.command("RENAME", "a", "b")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> redis.command("DEL", "a", "b")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> redis.key("has space")).isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void commandsAndScriptsStayInTheAppsOwnSpace() {
        String url = System.getenv("BAOBAB_REDIS_TEST_URL");
        assumeTrue(url != null && !url.isBlank(), "BAOBAB_REDIS_TEST_URL is not set");
        var connections = new LettuceConnectionFactory(LettuceConnectionFactory.createRedisConfiguration(url));
        connections.afterPropertiesSet();
        try {
            var template = new StringRedisTemplate(connections);
            template.afterPropertiesSet();
            String prefix = "test-" + UUID.randomUUID().toString().substring(0, 8) + ":";
            var loan = new ScopedRedis(template, prefix, "loan", null, ScopedRedis.scriptCache());
            TenantContext.setCurrent(TenantContext.system("alpha"));

            assertThat(loan.command("HINCRBY", "branch-totals", "harare", "1250")).isEqualTo(1250L);
            assertThat(loan.command("hincrby", "branch-totals", "harare", "50")).isEqualTo(1300L);
            assertThat(loan.command("HGETALL", "branch-totals")).isEqualTo(List.of("harare", "1300"));
            assertThat(loan.command("SET", "stage", "draft")).isEqualTo("OK");
            assertThat(loan.command("GET", "missing")).isNull();
            assertThat(template.opsForHash().get(prefix + "alpha:app:loan:branch-totals", "harare")).isEqualTo("1300");

            Object moved = loan.script("if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('set', KEYS[1], ARGV[2]) end return false",
                    List.of("stage"), List.of("draft", "sent"));
            assertThat(moved).isEqualTo("OK");
            assertThat(loan.command("GET", "stage")).isEqualTo("sent");
            assertThat(loan.script("return 7", List.of(), List.of())).isEqualTo(7L);

            TenantContext.setCurrent(TenantContext.system("beta"));
            assertThat(loan.command("GET", "stage")).as("each workspace has its own keys").isNull();
            assertThat(loan.inWorkspace("alpha").command("GET", "stage")).isEqualTo("sent");
            var other = new ScopedRedis(template, prefix, "billing", null, ScopedRedis.scriptCache());
            assertThat(other.inWorkspace("alpha").command("GET", "stage")).as("each app has its own keys").isNull();
            assertThat(loan.siteWide().key("x")).isEqualTo(prefix + "site:app:loan:x");
            template.delete(template.keys(prefix + "*"));
        } finally {
            connections.destroy();
        }
    }
}
