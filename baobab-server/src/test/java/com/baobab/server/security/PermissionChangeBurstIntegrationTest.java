package com.baobab.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Many permission changes at once on a small connection pool: each save's after-commit work must not need a second
 * connection while it holds the first, or the pool deadlocks until its timeout.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "spring.datasource.hikari.maximum-pool-size=4", "spring.datasource.hikari.connection-timeout=10000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class PermissionChangeBurstIntegrationTest {

    @Autowired MockMvc mvc;

    @Test
    void fortyRoleSavesAtOnceOnFourConnectionsAllFinishQuickly() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        ExecutorService pool = Executors.newFixedThreadPool(40);
        try {
            List<Callable<Integer>> saves = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                String name = "Burst " + run + " " + i;
                saves.add(() -> mvc.perform(post("/api/document/Role")
                                .header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", BaobabSecurityService.ADMIN_EMAIL)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + name + "\"}"))
                        .andReturn().getResponse().getStatus());
            }
            long start = System.nanoTime();
            List<Future<Integer>> results = pool.invokeAll(saves);
            Duration took = Duration.ofNanos(System.nanoTime() - start);
            for (Future<Integer> result : results) assertThat(result.get()).isEqualTo(201);
            assertThat(took).as("no save waited for a connection timeout").isLessThan(Duration.ofSeconds(8));
        } finally {
            pool.shutdownNow();
        }
    }
}
