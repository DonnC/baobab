package com.baobab.server.api;

import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.files.BaobabFileService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BaobabDocumentPayloadNormalizerTest {

    @Test
    void helpWrittenInTheLayoutIsNeverStoredWithTheRecord() throws Exception {
        JsonNode schema = JsonMapper.builderWithJackson2Defaults().build().readTree("""
                {"sections": [{"columns": [{"fields": [
                  {"fieldname": "rule_name", "fieldtype": "Data"},
                  {"fieldname": "help", "fieldtype": "Html", "options": "<p>Short help</p>"},
                  {"fieldname": "stats", "fieldtype": "Html"}
                ]}]}]}
                """);
        BaobabDocumentAuthoringService authoring = mock(BaobabDocumentAuthoringService.class);
        when(authoring.findWithCustomizations("NotificationRule"))
                .thenReturn(Optional.of(new BaobabDocumentAuthoringRecord("NotificationRule", schema, null, null)));
        BaobabDocumentPayloadNormalizer normalizer =
                new BaobabDocumentPayloadNormalizer(authoring, mock(BaobabFileService.class));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rule_name", "Overdue");
        payload.put("help", "");
        payload.put("stats", "<b>3</b> open");

        Map<String, Object> normalized = normalizer.normalize("NotificationRule", payload, null, null);

        assertThat(normalized).containsEntry("rule_name", "Overdue")
                .containsEntry("stats", "<b>3</b> open")
                .doesNotContainKey("help");
    }
}
