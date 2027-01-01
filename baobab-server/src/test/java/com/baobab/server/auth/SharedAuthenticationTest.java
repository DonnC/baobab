package com.baobab.server.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.shared.MemorySharedStore;
import org.junit.jupiter.api.Test;

class SharedAuthenticationTest {

    @Test
    void loginLimitsAreSharedByEveryServerAndResetAfterTheWindow() throws Exception {
        MemorySharedStore redis = new MemorySharedStore(10_000);   // what both servers' Redis holds
        var first = new LoginRateLimiter(2, 10, 1, new BaobabLimits(redis));
        var second = new LoginRateLimiter(2, 10, 1, new BaobabLimits(redis));
        assertThat(first.account("tenant-a", "ALICE").allowed()).isTrue();
        assertThat(second.account("tenant-a", "alice").allowed()).isTrue();
        assertThat(first.account("tenant-a", "alice").allowed()).isFalse();
        assertThat(first.account("tenant-a", "alice").retryAfterSeconds()).isBetween(1L, 1L);
        assertThat(second.account("tenant-b", "alice").allowed()).isTrue();
        Thread.sleep(1_100);
        assertThat(second.account("tenant-a", "alice").allowed()).isTrue();
    }

    @Test
    void aWorkspaceMayAllowFewerWrongPasswordsButNeverMore() {
        var limits = new LoginRateLimiter(3, 10, 60, new BaobabLimits(new MemorySharedStore(10_000)));
        limits.limitAccountsBy(tenant -> tenant.equals("strict") ? 1 : 50);
        assertThat(limits.account("strict", "bob").allowed()).isTrue();
        assertThat(limits.account("strict", "bob").allowed()).isFalse();
        for (int i = 0; i < 3; i++) assertThat(limits.account("relaxed", "bob").allowed()).isTrue();
        assertThat(limits.account("relaxed", "bob").allowed()).as("the server's limit still holds").isFalse();
    }
}
