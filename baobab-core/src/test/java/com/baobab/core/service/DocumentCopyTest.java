package com.baobab.core.service;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentCopyTest {

    @Test
    void leavesOutIdentityUniqueMarkedAndSecretFieldsAlsoInRows() {
        BResourceDefinition part = type(field("title", BFieldType.DATA, null, false, false), field("invoiced", BFieldType.CHECK, null, false, true));
        BResourceDefinition job = type(field("subject", BFieldType.DATA, null, false, false), field("code", BFieldType.DATA, null, true, false),
                field("approved_by", BFieldType.DATA, null, false, true), field("pin", BFieldType.SECRET, null, false, false),
                field("parts", BFieldType.TABLE, "Part", false, false));
        BResourceRegistry registry = mock(BResourceRegistry.class);
        when(registry.getRequired("Job")).thenReturn(job);
        when(registry.getRequired("Part")).thenReturn(part);
        GenericDocument record = new GenericDocument();
        record.setResourceType("Job");
        record.setName("JOB-1");
        record.setData(Map.of("subject", "Pump", "code", "A1", "approved_by", "Ana", "pin", "1234",
                "parts", List.of(Map.of("id", "row", "title", "Seal", "invoiced", true))));

        assertThat(DocumentCopy.values(registry, record))
                .isEqualTo(Map.of("subject", "Pump", "parts", List.of(Map.of("title", "Seal"))));
    }

    private static BResourceDefinition type(BFieldDefinition... fields) {
        BResourceDefinition definition = mock(BResourceDefinition.class);
        when(definition.fields()).thenReturn(List.of(fields));
        return definition;
    }

    private static BFieldDefinition field(String name, BFieldType type, String options, boolean unique, boolean noCopy) {
        return new BFieldDefinition(name, name, name, type, FieldStorage.JSONB, false, null, false, false, options, unique, null, noCopy);
    }
}
