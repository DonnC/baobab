package com.baobab.core.service;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabExceptionLoggerTest {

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
}
