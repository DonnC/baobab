package com.baobab.core.persistence;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BaobabDBSaveOptimizationTest {

    @Test
    void shouldReturnSameDocumentWithoutReloadingAfterSave() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.update(any(String.class), any(Object[].class))).thenReturn(1);

        BaobabDB baobabDB = new BaobabDB(jdbcTemplate, JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner());
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                false,
                "TASK-{#####}",
                false,
                List.of(new BFieldDefinition(
                        "task-title",
                        "title",
                        "Title",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));

        GenericDocument document = new GenericDocument();
        document.setId(UUID.randomUUID());
        document.setName("TASK-00001");
        document.setCreatedAt(Instant.parse("2026-06-07T10:00:00Z"));
        document.setModifiedAt(Instant.parse("2026-06-07T10:00:00Z"));
        document.setDocstatus(0);
        document.getData().put("title", "Fast path");

        GenericDocument saved = (GenericDocument) baobabDB.save(definition, document);

        assertThat(saved).isSameAs(document);
        verify(jdbcTemplate, never()).query(any(String.class), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void shouldPrepareInsertWhenOptionalPhysicalFieldsAreNull() {
        BaobabDB baobabDB = new BaobabDB(JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner());
        BResourceDefinition definition = new BResourceDefinition(
                "ExceptionLog",
                "Exception Log",
                "core",
                "tabExceptionLog",
                true,
                "UUID",
                false,
                true,
                false,
                null,
                List.of(
                        new BFieldDefinition("exception-title", "title", "Title", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("exception-error-code", "error_code", "Error Code", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, true, false),
                        new BFieldDefinition("exception-path", "request_path", "Request Path", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, false)
                ));

        GenericDocument document = new GenericDocument();
        document.setResourceType("ExceptionLog");
        document.setId(UUID.randomUUID());
        document.setName(UUID.randomUUID().toString());
        document.setTenantId("tenant-alpha");
        document.setOwner("developer@baobab.local");
        document.setCreatedAt(Instant.parse("2026-07-14T12:00:00Z"));
        document.setModifiedAt(Instant.parse("2026-07-14T12:00:00Z"));
        document.setCreatedBy("developer@baobab.local");
        document.setModifiedBy("developer@baobab.local");
        document.setDocstatus(0);
        document.setVersion(1L);
        document.getData().put("title", "Async log failed");
        document.getData().put("error_code", null);
        document.getData().put("request_path", null);

        assertThatCode(() -> baobabDB.prepareInsert(definition, document))
                .doesNotThrowAnyException();
    }
}
