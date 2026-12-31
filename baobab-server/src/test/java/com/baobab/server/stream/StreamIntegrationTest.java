package com.baobab.server.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.Baobab;
import com.baobab.core.security.TenantContext;
import com.baobab.core.stream.BaobabOnStream;
import com.baobab.core.stream.StreamEvent;
import com.baobab.server.BaobabServerApplication;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** A bean method marked @BaobabOnStream gets each event added, in the event's workspace. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
@Import(StreamIntegrationTest.Handlers.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class StreamIntegrationTest {

    @TestConfiguration
    static class Handlers {
        @Bean
        Ledger ledger() {
            return new Ledger();
        }
    }

    static class Ledger {
        final BlockingQueue<String> posted = new LinkedBlockingQueue<>();

        @BaobabOnStream(stream = "test.payments", group = "ledger")
        void post(StreamEvent payment) {
            posted.add(payment.text("ref") + "@" + TenantContext.requireTenantId());
        }
    }

    @Autowired Ledger ledger;

    @Test
    void aMarkedMethodHandlesEachEventInItsWorkspace() throws Exception {
        String ref = UUID.randomUUID().toString().substring(0, 8);
        Thread.sleep(500); // the handler's group starts at the stream's end
        TenantContext.runAs(TenantContext.system("default"), () -> Baobab.streams().named("test.payments").add(Map.of("ref", ref)));
        String posted = null;
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            String next = ledger.posted.poll(500, TimeUnit.MILLISECONDS);
            if (next != null && next.startsWith(ref)) { posted = next; break; }
        }
        assertThat(posted).isEqualTo(ref + "@default");
    }
}
