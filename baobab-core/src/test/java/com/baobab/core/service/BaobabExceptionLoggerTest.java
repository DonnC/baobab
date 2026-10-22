package com.baobab.core.service;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class BaobabExceptionLoggerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldInferThrowableAndRequestFieldsFromBuilder() {
        LinkedHashMap<String, Object> headers = new LinkedHashMap<>();
        headers.put("X-Baobab-Tenant", "tenant-alpha");
        headers.put("Authorization", "secret-token");

        BaobabExceptionLogger.ExceptionLogCommand command = BaobabExceptionLogger.ExceptionLogCommand.builder("Task hook failed")
                .source("task")
                .errorCode("ERR-TASK-001")
                .referenceDoctype("Task")
                .referenceId(UUID.fromString("0cd0e40d-4647-4fc1-bb68-349b5f01d218"))
                .message("Custom task failure")
                .throwable(new IllegalStateException("Original message"))
                .requestContext("POST", "/api/document/Task", "limit=20", headers)
                .snapshot(Map.of("phase", "before_save"))
                .build();

        assertThat(command.title()).isEqualTo("Task hook failed");
        assertThat(command.source()).isEqualTo("task");
        assertThat(command.exceptionClass()).isEqualTo(IllegalStateException.class.getName());
        assertThat(command.requestMethod()).isEqualTo("POST");
        assertThat(command.requestPath()).isEqualTo("/api/document/Task");
        assertThat(command.message()).isEqualTo("Custom task failure");
        assertThat(command.stackTrace()).contains("IllegalStateException");
        assertThat(command.snapshot()).containsEntry("phase", "before_save");
        assertThat(command.requestDetails()).containsEntry("method", "POST");
        assertThat(command.requestDetails()).containsEntry("path", "/api/document/Task");
        assertThat(command.requestDetails()).containsKey("headers");
    }

    @Test
    void shouldCaptureTenantExecutionWhenQueueingAsyncExceptionLog() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        com.fasterxml.jackson.databind.ObjectMapper objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService, objectMapper, eventPublisher);

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "developer@baobab.local", Set.of("Developer"), false));
        try {
            logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Task hook failed")
                    .source("task")
                    .build());
        } finally {
            TenantContext.clear();
        }

        verify(eventPublisher).publishEvent(argThat((Object event) ->
                event instanceof BaobabExceptionLogger.ExceptionLogRequestedEvent requested
                        && "Task hook failed".equals(requested.command().title())
                        && requested.execution() != null
                        && "tenant-alpha".equals(requested.execution().tenantId())
                        && "developer@baobab.local".equals(requested.execution().userId())));
    }

    @Test
    void shouldFallbackToDefaultTenantExecutionWhenQueueingOutsideTenantContext() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        com.fasterxml.jackson.databind.ObjectMapper objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService, objectMapper, eventPublisher);

        TenantContext.clear();
        logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Background task failed")
                .source("system")
                .build());

        verify(eventPublisher).publishEvent(argThat((Object event) ->
                event instanceof BaobabExceptionLogger.ExceptionLogRequestedEvent requested
                        && requested.execution() != null
                        && BaobabConstants.DEFAULT_TENANT.equals(requested.execution().tenantId())
                        && BaobabConstants.DEFAULT_ACTOR.equals(requested.execution().userId())));
    }

    @Test
    void shouldPersistExceptionLogWithFallbackTenantExecutionWhenCalledOutsideTenantContext() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        com.fasterxml.jackson.databind.ObjectMapper objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService, objectMapper, eventPublisher);
        when(exceptionLogService.insert(
                org.mockito.ArgumentMatchers.eq(BaobabConstants.Resources.EXCEPTION_LOG),
                org.mockito.ArgumentMatchers.any(ExceptionLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));

        TenantContext.clear();
        ExceptionLog saved = logger.log(BaobabExceptionLogger.ExceptionLogCommand.builder("Background failure")
                .source("system")
                .message("Background exploded")
                .build());

        assertThat(saved.getTenantId()).isEqualTo(BaobabConstants.DEFAULT_TENANT);
        assertThat(saved.getOwner()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(saved.getCreatedBy()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(saved.getModifiedBy()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(TenantContext.current()).isEmpty();
    }
}
