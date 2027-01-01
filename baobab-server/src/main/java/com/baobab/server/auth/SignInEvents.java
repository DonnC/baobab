package com.baobab.server.auth;

import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Publishes {@link BaobabSignInEvent}s off the sign-in request, on one Baobab thread with a queue of
 * {@value #QUEUE} events. A listener that throws is logged and the others still run; when the queue is full the
 * event is dropped and counted, so sign-in never waits on an app.
 */
public class SignInEvents {
    static final int QUEUE = 1_000;
    private static final Logger log = LoggerFactory.getLogger(SignInEvents.class);

    private final ApplicationEventPublisher publisher;
    private final Counter dropped;
    private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE), runnable -> {
                Thread thread = new Thread(runnable, "baobab-signin-events");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    public SignInEvents(ApplicationEventPublisher publisher, ObjectProvider<MeterRegistry> meters) {
        this.publisher = publisher;
        MeterRegistry registry = meters.getIfAvailable();
        this.dropped = registry == null ? null : Counter.builder("baobab.signin.events.dropped")
                .description("Sign-in events dropped because listeners fell behind").register(registry);
    }

    /** Publishes an outcome of the current request. */
    public void publish(BaobabSignInEvent.Outcome outcome, String tenant, String username, String method, String reason) {
        String address = "unknown";
        String agent = "";
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servlet) {
            address = servlet.getRequest().getRemoteAddr();
            String header = servlet.getRequest().getHeader("User-Agent");
            agent = header == null ? "" : header.length() > 300 ? header.substring(0, 300) : header;
        }
        publish(new BaobabSignInEvent(outcome, tenant == null ? "" : tenant, username == null ? "" : username,
                address, agent, method, reason == null ? "" : reason, Instant.now()));
    }

    void publish(BaobabSignInEvent event) {
        try {
            delivery.execute(() -> {
                try {
                    TenantContext.runAs(TenantContext.system(event.tenantId().isBlank() ? BaobabConstants.DEFAULT_TENANT : event.tenantId()),
                            () -> publisher.publishEvent(event));
                } catch (RuntimeException failure) {
                    log.warn("A sign-in event listener failed: {}", failure.getMessage());
                }
            });
        } catch (RejectedExecutionException full) {
            if (dropped != null) dropped.increment();
        }
    }

    @PreDestroy
    void stop() {
        delivery.shutdown();
    }
}
