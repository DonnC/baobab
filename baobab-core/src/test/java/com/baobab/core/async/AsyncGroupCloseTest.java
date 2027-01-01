package com.baobab.core.async;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.exception.BaobabAsyncException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Closing a group waits for the forks it stopped to end, so a fork that stops when asked never acts afterwards. */
class AsyncGroupCloseTest {

    @Test
    void aStoppedForkHasEndedWhenTheGroupCloses() throws Exception {
        BaobabAsync engine = new BaobabAsync();
        CountDownLatch entered = new CountDownLatch(1);
        AtomicBoolean ended = new AtomicBoolean();
        try {
            try (AsyncGroup group = engine.run().within(Duration.ofMillis(60)).group()) {
                group.fork(() -> {
                    entered.countDown();
                    try {
                        Thread.sleep(10_000);
                    } catch (InterruptedException stopped) {
                        Thread.sleep(200); // tidies up a little after being stopped
                        ended.set(true);
                    }
                    return 1;
                });
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(group::join).isInstanceOf(BaobabAsyncException.class);
            }
            assertThat(ended).as("the fork finished before close returned").isTrue();
        } finally {
            engine.stop();
        }
    }
}
