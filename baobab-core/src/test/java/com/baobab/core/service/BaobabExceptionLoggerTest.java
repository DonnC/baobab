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
                .referenceType("Task")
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
        tools.jackson.databind.ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService, objectMapper, eventPublisher);

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "developer@baobab.local", Set.of("Developer"), false));
        try {
            logger.log(BaobabExceptionLogger.ExceptionLogCommand.builder("Task hook failed")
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
        tools.jackson.databind.ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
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
        tools.jackson.databind.ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService, objectMapper, eventPublisher);
        when(exceptionLogService.insert(
                org.mockito.ArgumentMatchers.eq(BaobabConstants.Resources.EXCEPTION_LOG),
                org.mockito.ArgumentMatchers.any(ExceptionLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));

        TenantContext.clear();
        ExceptionLog saved = logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder("Background failure")
                .source("system")
                .message("Background exploded")
                .build());

        assertThat(saved.getTenantId()).isEqualTo(BaobabConstants.DEFAULT_TENANT);
        assertThat(saved.getOwner()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(saved.getCreatedBy()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(saved.getModifiedBy()).isEqualTo(BaobabConstants.DEFAULT_ACTOR);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void shouldCountARepeatOnTheRecentEntryInsteadOfAddingAnother() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService,
                tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), mock(ApplicationEventPublisher.class));
        ExceptionLog recent = new ExceptionLog();
        recent.setName("log-1");
        recent.setOccurrences(4);
        when(exceptionLogService.findRecent(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Optional.of(recent));
        when(exceptionLogService.recordRepeat(org.mockito.ArgumentMatchers.eq(recent), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("req-9"), org.mockito.ArgumentMatchers.eq("10.0.0.7"))).thenReturn(true);

        ExceptionLog logged = logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder("Unhandled API Exception")
                .source("api")
                .throwable(new IllegalStateException("boom"))
                .caller("req-9", "10.0.0.7", "Mozilla/5.0")
                .build());

        assertThat(logged).isSameAs(recent);
        org.mockito.Mockito.verify(exceptionLogService, org.mockito.Mockito.never())
                .insert(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(ExceptionLog.class));
    }

    @Test
    void shouldLogEveryOccurrenceWhenTheWindowIsOff() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService,
                tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), mock(ApplicationEventPublisher.class));
        logger.setRepeatWindowSeconds(0);
        when(exceptionLogService.insert(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(ExceptionLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));

        ExceptionLog logged = logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder("Failure").source("api").message("x").build());

        assertThat(logged.getOccurrences()).isEqualTo(1);
        org.mockito.Mockito.verify(exceptionLogService, org.mockito.Mockito.never())
                .findRecent(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldRecordWhatBrokeWhereAndForWhomWithSecretsMaskedAtEveryDepth() {
        ExceptionLogService exceptionLogService = mock(ExceptionLogService.class);
        BaobabExceptionLogger logger = new BaobabExceptionLogger(exceptionLogService,
                tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), mock(ApplicationEventPublisher.class));
        when(exceptionLogService.insert(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(ExceptionLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(1));
        java.util.Map<String, Object> headers = new java.util.LinkedHashMap<>();
        headers.put("Authorization", "Bearer abc");
        headers.put("Cookie", "baobab_session=xyz");
        headers.put("User-Agent", "Mozilla/5.0");

        ExceptionLog logged = logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder("Unhandled API Exception")
                .source("api")
                .throwable(new IllegalStateException("save failed", new java.sql.SQLException("column \"user\" does not exist")))
                .requestContext("POST", "/api/document/Task", null, headers)
                .caller("req-1", "10.0.0.7", null)
                .build());

        assertThat(logged.getRootCause()).isEqualTo("java.sql.SQLException: column \"user\" does not exist");
        assertThat(logged.getOrigin()).contains("BaobabExceptionLoggerTest");
        assertThat(logged.getUserAgent()).isEqualTo("Mozilla/5.0");
        assertThat(logged.getClientIp()).isEqualTo("10.0.0.7");
        assertThat(logged.getServer()).isNotBlank();
        assertThat(logged.getRequestDetails()).doesNotContain("Bearer abc", "xyz").contains("Mozilla/5.0");
    }

    @Test
    void shouldGroupTheSameFaultAcrossDifferentRecords() {
        String first = BaobabExceptionLogger.fingerprint(BaobabExceptionLogger.ExceptionLogCommand.builder("Hook failed")
                .source("api").message("Task 3f1e2a4b-1111-2222-3333-444455556666 failed at row 12")
                .requestContext("PUT", "/api/document/Task/TSK-2026-00012", null, null).build());
        String second = BaobabExceptionLogger.fingerprint(BaobabExceptionLogger.ExceptionLogCommand.builder("Hook failed")
                .source("api").message("Task 9a9a9a9a-1111-2222-3333-444455556666 failed at row 80")
                .requestContext("PUT", "/api/document/Task/TSK-2026-00080", null, null).build());
        String other = BaobabExceptionLogger.fingerprint(BaobabExceptionLogger.ExceptionLogCommand.builder("Hook failed")
                .source("api").message("Project failed")
                .requestContext("PUT", "/api/document/Project/PRJ-1", null, null).build());

        assertThat(first).isEqualTo(second).isNotEqualTo(other);
    }
}
