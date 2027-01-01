package com.baobab.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabAuthenticationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityPosture;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.server.BaobabServerApplication;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * What a security monitoring app needs, used as an app would: sign-in events, a hook on every document type, and the
 * read-only security posture.
 */
@SpringBootTest(classes = {BaobabServerApplication.class, SecurityMonitoringIntegrationTest.Monitor.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityMonitoringIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired Watcher watcher;
    @Autowired DocumentService<BaobabDocument> documents;
    @MockitoBean BaobabAuthenticationProvider people;

    @TestConfiguration
    static class Monitor {
        @Bean Watcher watcher(DocumentService<BaobabDocument> documents) {
            return new Watcher(documents);
        }
    }

    /** As an app's component: counts sign-in outcomes and changes to any document type. */
    static class Watcher {
        private final DocumentService<BaobabDocument> documents;

        Watcher(DocumentService<BaobabDocument> documents) {
            this.documents = documents;
        }

        final List<BaobabSignInEvent> signIns = new CopyOnWriteArrayList<>();
        final Map<String, AtomicInteger> deleted = new ConcurrentHashMap<>();
        final AtomicInteger saved = new AtomicInteger();
        final List<String> seen = new CopyOnWriteArrayList<>();
        final List<String> threads = new CopyOnWriteArrayList<>();

        @EventListener
        void on(BaobabSignInEvent event) {
            signIns.add(event);
            threads.add(Thread.currentThread().getName());
        }

        @BaobabHook(resource = "*", event = HookEvent.AFTER_DELETE, mode = HookExecutionMode.ASYNC)
        public void anyDeleted(BaobabDocument document, HookContext context) {
            deleted.computeIfAbsent(context.documentType(), type -> new AtomicInteger()).incrementAndGet();
        }

        /** Saves a page of its own for each save it sees: that save must not call it again. */
        @BaobabHook(resource = "*", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
        public void anySaved(BaobabDocument document, HookContext context) {
            String title = String.valueOf(document.fieldValue("title"));
            if (!"WebPage".equals(context.documentType()) || !(title.startsWith("Monitored") || title.startsWith("Alert"))) return;
            seen.add(String.valueOf(document.fieldValue("title")) + "@" + Thread.currentThread().getName());
            if (saved.incrementAndGet() > 5) return;
            Baobab.asSystem(() -> page(documents, "Alert " + System.nanoTime()));
        }
    }

    @Test
    void failedSignInsArriveAsEventsOffTheRequestWithoutAnySecret() throws Exception {
        when(people.authenticate(any())).thenThrow(new BaobabAuthenticationException(
                BaobabAuthenticationException.Reason.INVALID_CREDENTIALS, "wrong"));
        for (int attempt = 0; attempt < 5; attempt++) {
            mvc.perform(post("/api/auth/login").contentType("application/json").header("User-Agent", "probe/1.0")
                    .content("{\"username\":\"mallory@example.com\",\"password\":\"guess-" + attempt + "\"}"));
        }
        await(() -> watcher.signIns.stream().filter(event -> event.username().equals("mallory@example.com")).count() >= 5);
        List<BaobabSignInEvent> failures = watcher.signIns.stream().filter(event -> event.username().equals("mallory@example.com")).toList();
        assertThat(failures).allSatisfy(event -> {
            assertThat(event.outcome()).isEqualTo(BaobabSignInEvent.Outcome.FAILED);
            assertThat(event.method()).isEqualTo(BaobabSignInEvent.PASSWORD);
            assertThat(event.reason()).isEqualTo("invalid credentials");
            assertThat(event.address()).isNotBlank();
            assertThat(event.userAgent()).isEqualTo("probe/1.0");
            assertThat(event.toString()).doesNotContain("guess-");
        });
        assertThat(watcher.threads).contains("baobab-signin-events");
    }

    @Test
    void aHookOnEveryDocumentTypeSeesDeletesAndIsNotCalledByWhatItSaves() throws Exception {
        TenantContext.setCurrent(new TenantExecution("default", "admin@baobab.local", Set.of(), true));
        BaobabDocument first;
        BaobabDocument second;
        try {
            first = page(documents, "Monitored one");
            second = page(documents, "Monitored two");
            documents.delete(first);
            documents.delete(second);
        } finally {
            TenantContext.clear();
        }
        await(() -> watcher.deleted.getOrDefault("WebPage", new AtomicInteger()).get() >= 2);
        assertThat(watcher.deleted.get("WebPage").get()).isEqualTo(2);
        // Each of the two pages saved one alert page; those saves did not call the hook again.
        await(() -> watcher.saved.get() >= 2);
        Thread.sleep(500);
        assertThat(watcher.saved.get()).as(String.join(" | ", watcher.seen)).isEqualTo(2);
        assertThat(watcher.seen).noneMatch(title -> title.startsWith("Alert"));
    }

    @Test
    void theSecurityPostureGivesFactsToSystemManagersOnly() throws Exception {
        TenantContext.setCurrent(new TenantExecution("default", "admin@baobab.local", Set.of(), true));
        BaobabSecurityPosture posture;
        try {
            posture = Baobab.securityPosture();
        } finally {
            TenantContext.clear();
        }
        assertThat(posture.passwordMinimumLength()).isGreaterThanOrEqualTo(8);
        assertThat(posture.accountAttempts()).isPositive();
        assertThat(posture.developmentSignIn()).isTrue(); // the test profile turns it on
        assertThat(posture.directorySignIn()).isFalse();
        assertThat(posture.systemManagers()).isPositive();

        mvc.perform(get("/api/system/security/posture").header("X-Baobab-Tenant", "default")
                        .header("X-Baobab-Actor", "admin@baobab.local"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordMinimumLength").isNumber())
                .andExpect(jsonPath("$.developmentSignIn").value(true));
        mvc.perform(get("/api/system/security/posture").header("X-Baobab-Tenant", "default")
                        .header("X-Baobab-Actor", "developer@baobab.local"))
                .andExpect(status().isForbidden());
    }

    private static BaobabDocument page(DocumentService<BaobabDocument> documents, String title) {
        GenericDocument page = new GenericDocument();
        page.setResourceType("WebPage");
        documents.hydrateDocument("WebPage", page, Map.of("title", title, "module", "testapp",
                "route_path", "/monitored-" + Math.abs(title.hashCode()) + "-" + System.nanoTime(), "enabled", true, "template", "<p>x</p>"));
        return documents.insert("WebPage", page);
    }

    private static void await(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 100 && !done.getAsBoolean(); i++) Thread.sleep(100);
        assertThat(done.getAsBoolean()).as("waited 10 seconds").isTrue();
    }
}
