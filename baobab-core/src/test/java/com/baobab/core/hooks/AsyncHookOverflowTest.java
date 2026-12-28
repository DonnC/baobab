package com.baobab.core.hooks;

import com.baobab.core.async.BaobabAsync;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A full server never loses an async hook: it waits as a background job, or runs on the saving thread. */
class AsyncHookOverflowTest {

    private static HookRegistration hook(DocumentHook handler) {
        return new HookRegistration("Invoice", HookEvent.AFTER_SAVE, HookSource.ANNOTATED, HookExecutionMode.ASYNC,
                handler, "crm#push", 0, 1);
    }

    private static GenericDocument invoice() {
        GenericDocument document = new GenericDocument();
        document.setName("INV-1");
        return document;
    }

    @Test
    @SuppressWarnings("unchecked")
    void aHookThatFindsTheServerFullWaitsAsABackgroundJob() throws Exception {
        BaobabAsync full = new BaobabAsync(1, Map.of(), null, null);
        CountDownLatch release = new CountDownLatch(1);
        try {
            full.run().background(() -> release.await(5, TimeUnit.SECONDS));
            AsyncHookReplay replay = mock(AsyncHookReplay.class);
            when(replay.canMove(any(), any())).thenReturn(true);
            ObjectProvider<AsyncHookReplay> provider = mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(replay);
            AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(full, null, null);
            dispatcher.setReplay(provider);
            AtomicReference<Thread> ranOn = new AtomicReference<>();
            HookRegistration registration = hook((document, context) -> ranOn.set(Thread.currentThread()));
            TenantContext.runAs(TenantContext.system("acme"), () ->
                    dispatcher.dispatch(List.of(registration), invoice(), HookContext.fromTenantContext(Map.of())));
            verify(replay).move(any(), any(), any());
            assertThat(ranOn.get()).isNull();
        } finally {
            release.countDown();
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void theJobRunsTheHookLaterAsThePersonWhoSavedOnTheRecordAsItIsThen() {
        HookManager hooks = mock(HookManager.class);
        AtomicReference<String> ranAs = new AtomicReference<>();
        AtomicReference<Object> ranOn = new AtomicReference<>();
        HookRegistration registration = hook((document, context) -> {
            ranAs.set(TenantContext.requireTenantId() + "/" + context.userId());
            ranOn.set(document);
        });
        when(hooks.asyncRegistration("Invoice", HookEvent.AFTER_SAVE, "crm#push")).thenReturn(java.util.Optional.of(registration));
        GenericDocument current = invoice();
        com.baobab.core.service.DocumentService service = mock(com.baobab.core.service.DocumentService.class);
        when(service.getDocument("Invoice", "INV-1")).thenReturn(java.util.Optional.of(current));
        com.baobab.core.registry.DocumentServiceRegistry documents = mock(com.baobab.core.registry.DocumentServiceRegistry.class);
        when(documents.getServiceByName("Invoice")).thenReturn(java.util.Optional.of(service));
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(Runnable::run);
        AsyncHookReplay replay = new AsyncHookReplay(provider(hooks), provider(dispatcher), provider(documents), provider(null));
        replay.replay(Map.of("resource", "Invoice", "event", "AFTER_SAVE", "hook", "crm#push", "record", "INV-1",
                "tenant", "acme", "user", "clerk@example.org", "roles", List.of("Clerk"), "system", false));
        assertThat(ranAs.get()).isEqualTo("acme/clerk@example.org");
        assertThat(ranOn.get()).isSameAs(current);
        // A record deleted while its hook waited is skipped.
        when(service.getDocument("Invoice", "INV-1")).thenReturn(java.util.Optional.empty());
        ranOn.set(null);
        replay.replay(Map.of("resource", "Invoice", "event", "AFTER_SAVE", "hook", "crm#push", "record", "INV-1",
                "tenant", "acme", "user", "clerk@example.org", "roles", List.of("Clerk"), "system", false));
        assertThat(ranOn.get()).isNull();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        when(provider.getObject()).thenReturn(value);
        return provider;
    }

    @Test
    void aHookThatCannotWaitAsAJobRunsOnTheSavingThread() throws Exception {
        BaobabAsync full = new BaobabAsync(1, Map.of(), null, null);
        CountDownLatch release = new CountDownLatch(1);
        try {
            full.run().background(() -> release.await(5, TimeUnit.SECONDS));
            AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(full, null, null);
            AtomicReference<Thread> ranOn = new AtomicReference<>();
            HookRegistration registration = hook((document, context) -> ranOn.set(Thread.currentThread()));
            TenantContext.runAs(TenantContext.system("acme"), () ->
                    dispatcher.dispatch(List.of(registration), invoice(), HookContext.fromTenantContext(Map.of())));
            assertThat(ranOn.get()).isSameAs(Thread.currentThread());
        } finally {
            release.countDown();
        }
    }

    @Test
    void eachAnnotatedHookHasItsOwnKeySoAJobRunsTheRightOne() {
        HookManager hooks = new HookManager();
        java.util.List<String> ran = new java.util.ArrayList<>();
        hooks.registerAsync("Invoice", HookEvent.AFTER_SAVE, 10, (document, context) -> ran.add("first"), "acme.Hooks#first");
        hooks.registerAsync("Invoice", HookEvent.AFTER_SAVE, 20, (document, context) -> ran.add("second"), "acme.Hooks#second");
        hooks.asyncRegistration("Invoice", HookEvent.AFTER_SAVE, "acme.Hooks#second").orElseThrow().handler().run(invoice(), null);
        assertThat(ran).containsExactly("second");
        // Two hooks sharing a key can't be told apart, so neither is found (and neither is moved to a job).
        hooks.registerAsync("Invoice", HookEvent.AFTER_SAVE, 30, (document, context) -> ran.add("third"), "acme.Hooks#second");
        assertThat(hooks.asyncRegistration("Invoice", HookEvent.AFTER_SAVE, "acme.Hooks#second")).isEmpty();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aHookThatWaitedKeepsTheEventsDetailsAndAFailureFailsItsJob() {
        HookManager hooks = mock(HookManager.class);
        AtomicReference<Object> action = new AtomicReference<>();
        HookRegistration registration = new HookRegistration("Invoice", HookEvent.WORKFLOW_TRANSITIONED, HookSource.ANNOTATED,
                HookExecutionMode.ASYNC, (document, context) -> {
                    action.set(context.metadata().get("action"));
                    throw new IllegalStateException("CRM is down");
                }, "crm#push", 0, 1);
        when(hooks.asyncRegistration("Invoice", HookEvent.WORKFLOW_TRANSITIONED, "crm#push")).thenReturn(java.util.Optional.of(registration));
        com.baobab.core.service.DocumentService service = mock(com.baobab.core.service.DocumentService.class);
        when(service.getDocument("Invoice", "INV-1")).thenReturn(java.util.Optional.of(invoice()));
        com.baobab.core.registry.DocumentServiceRegistry documents = mock(com.baobab.core.registry.DocumentServiceRegistry.class);
        when(documents.getServiceByName("Invoice")).thenReturn(java.util.Optional.of(service));
        AsyncHookReplay replay = new AsyncHookReplay(provider(hooks), provider(new AsyncHookDispatcher(Runnable::run)), provider(documents), provider(null));
        Map<String, Object> kept = AsyncHookReplay.plain(Map.of("action", "Approve", "from", "Review", "when", java.time.Instant.EPOCH, "bean", new Object()));
        assertThat(kept).containsEntry("action", "Approve").containsEntry("from", "Review").containsEntry("when", "1970-01-01T00:00:00Z")
                .doesNotContainKey("bean");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> replay.replay(Map.of("resource", "Invoice", "event", "WORKFLOW_TRANSITIONED",
                        "hook", "crm#push", "record", "INV-1", "tenant", "acme", "user", "clerk@example.org", "roles", List.of(),
                        "system", false, "metadata", kept)))
                .hasMessageContaining("CRM is down");
        assertThat(action.get()).isEqualTo("Approve");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pastTwoHundredWaitingHooksTheNextOnesWaitAsJobsAndWaitingOnesAreHandedOverAtShutdown() throws Exception {
        BaobabAsync async = new BaobabAsync(10_000, Map.of("hooks", 1), null, null);
        CountDownLatch release = new CountDownLatch(1);
        AsyncHookReplay replay = mock(AsyncHookReplay.class);
        when(replay.canMove(any(), any())).thenReturn(true);
        // Like the real replay, which writes a background job: it needs a workspace, which the stopping thread lacks.
        java.util.concurrent.atomic.AtomicInteger outsideWorkspace = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            if (!"acme".equals(TenantContext.current().map(execution -> execution.tenantId()).orElse(null))) outsideWorkspace.incrementAndGet();
            return null;
        }).when(replay).move(any(), any(), any());
        ObjectProvider<AsyncHookReplay> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(replay);
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(async, null, null);
        dispatcher.setReplay(provider);
        java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger();
        HookRegistration slow = hook((document, context) -> {
            ran.incrementAndGet();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            TenantContext.runAs(TenantContext.system("acme"), () -> {
                for (int i = 0; i < AsyncHookDispatcher.MAX_WAITING + 11; i++)
                    dispatcher.dispatch(List.of(slow), invoice(), HookContext.fromTenantContext(Map.of()));
            });
            // One runs, 200 wait in memory, the other 10 became jobs straight away.
            verify(replay, org.mockito.Mockito.times(10)).move(any(), any(), any());
            dispatcher.handOver();
            verify(replay, org.mockito.Mockito.times(10 + AsyncHookDispatcher.MAX_WAITING)).move(any(), any(), any());
            assertThat(outsideWorkspace.get()).as("hooks handed over outside their workspace").isZero();
        } finally {
            release.countDown();
        }
        Thread.sleep(200);
        assertThat(ran.get()).isEqualTo(1);
    }
}
