package com.baobab.server.persistence;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code Baobab.lock}: a second command on the same record waits for the first; another record doesn't. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
class RecordLockIntegrationTest {

    private static final TenantExecution ADMIN = new TenantExecution("default", "Administrator",
            Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);

    private static <T> T asAdmin(Supplier<T> work) {
        return TenantContext.callAs(ADMIN, work);
    }

    private String role(String name) {
        return asAdmin(() -> Baobab.asSystem(() -> {
            return Baobab.create("Role", Map.of("role_name", name)).getName();
        }));
    }

    @Test
    void aSecondCommandOnTheSameRecordWaitsAndAnotherRecordDoesNot() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String first = role("Lock A " + tag);
        String other = role("Lock B " + tag);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicLong releasedAt = new AtomicLong();

        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> asAdmin(() -> Baobab.transaction(() -> {
            assertThat(Baobab.lock("Role", first)).isTrue();
            held.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            releasedAt.set(System.nanoTime());
            return null;
        })));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

        // Another record is not held up by the first lock.
        assertThat(CompletableFuture.supplyAsync(() -> asAdmin(() -> Baobab.transaction(() -> Baobab.lock("Role", other))))
                .get(5, TimeUnit.SECONDS)).isTrue();

        // The same record waits until the holder's transaction ends.
        CompletableFuture<Long> waiter = CompletableFuture.supplyAsync(() -> asAdmin(() -> Baobab.transaction(() -> {
            Baobab.lock("Role", first);
            return System.nanoTime();
        })));
        Thread.sleep(300);
        assertThat(waiter).isNotDone();
        release.countDown();
        long lockedAt = waiter.get(10, TimeUnit.SECONDS);
        holder.get(10, TimeUnit.SECONDS);
        assertThat(lockedAt).isGreaterThanOrEqualTo(releasedAt.get());

        assertThat(asAdmin(() -> Baobab.transaction(() -> Baobab.lock("Role", "No such role " + tag)))).isFalse();
        assertThatThrownBy(() -> asAdmin(() -> Baobab.lock("Role", first)))
                .isInstanceOf(BaobabPersistenceException.class).hasMessageContaining("transaction");
    }
}
