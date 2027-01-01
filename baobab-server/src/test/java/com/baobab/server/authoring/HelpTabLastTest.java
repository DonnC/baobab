package com.baobab.server.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A form's Help tab is always its last, however the form was written. */
class HelpTabLastTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void helpMovesToTheEndAndFieldsAreAddedBeforeIt() throws Exception {
        JsonNode form = json.readTree("""
                {"is_stepper": true, "is_tabbed": true, "sections": [], "steps": [
                  {"id": "invoice-tab-main", "title": "Invoice", "sections": []},
                  {"id": "invoice-tab-help", "title": "Help", "sections": []},
                  {"id": "invoice-tab-lines", "title": "Lines", "sections": []}]}
                """);
        assertThat(VantSchemaFields.helpOutOfPlace(form)).isTrue();
        assertThat(VantSchemaFields.lastContentStep(form).path("title").asString()).isEqualTo("Lines");
        assertThat(VantSchemaFields.helpLast(form)).isTrue();
        assertThat(form.path("steps").get(2).path("title").asString()).isEqualTo("Help");
        assertThat(form.path("steps").get(1).path("title").asString()).isEqualTo("Lines");
        assertThat(VantSchemaFields.helpLast(form)).isFalse();
    }

    @Test
    void everyShippedFormKeepsHelpLast() throws Exception {
        for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:/baobab/authoring/*.document.json")) {
            JsonNode form = json.readTree(file.getInputStream());
            JsonNode layout = form.has("vant_schema") ? form.get("vant_schema") : form;
            assertThat(VantSchemaFields.helpOutOfPlace(layout)).as(file.getFilename()).isFalse();
        }
    }
}
