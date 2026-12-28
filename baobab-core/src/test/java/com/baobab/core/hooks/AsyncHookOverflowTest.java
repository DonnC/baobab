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
}
