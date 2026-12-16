package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** What an installed app gets from the platform for its own endpoints: versions and retries. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@AutoConfigureRestTestClient
class AppEndpointFeaturesTest {
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private RestTestClient client;
    @Autowired private JdbcClient jdbc;
    @Autowired private ObservationRegistry observations;

    @Test void withoutAVersionTheFirstOneAnswers() {
        call("/api/testapp/greeting").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.text").isEqualTo("Hello").jsonPath("$.attempts").doesNotExist();
    }

    @Test void aRequestedVersionAnswersAndItsCallIsRetried() {
        call("/api/testapp/greeting").header("X-Baobab-Api-Version", "2").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.attempts").isEqualTo(3);
    }

    @Test void aVersionNobodyOffersIsRefused() {
        call("/api/testapp/greeting").header("X-Baobab-Api-Version", "9").exchange().expectStatus().isBadRequest();
    }

    @Test void endpointsWithoutVersionsAnswerEveryKnownVersion() {
        call("/api/testapp/totals").header("X-Baobab-Api-Version", "2").exchange().expectStatus().isOk();
    }

    @Test void aWrongMethodIsTheCallersMistake() {
        client.put().uri("/api/testapp/totals").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN)
                .exchange().expectStatus().isEqualTo(405).expectBody().jsonPath("$.code").isEqualTo("ERR-HTTP-405");
    }

    @Test void appsGetAFluentJdbcClientAndAnObservationRegistry() {
        assertEquals(1, jdbc.sql("SELECT 1").query(Integer.class).single());
        assertFalse(observations.isNoop());
    }

    private RestTestClient.RequestHeadersSpec<?> call(String path) {
        return client.get().uri(path).header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN);
    }
}
