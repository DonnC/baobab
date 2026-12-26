package com.baobab.server.authoring;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ChildTableColumnsTest {
    private final JsonMapper mapper = JsonMapper.builder().build();

    private JsonNode json(String text) {
        return mapper.readTree(text.replace('\'', '"'));
    }

    @Test
    void aTableGetsItsColumnsFromTheChildFormWithHelpConditionsAndSections() {
        JsonNode form = json("{'sections':[{'columns':[{'fields':[{'fieldname':'steps','fieldtype':'ChildTable','options':'Step'}]}]}]}");
        JsonNode child = json("{'sections':["
                + "{'id':'generated_main','label':'Main','columns':[{'fields':[{'fieldname':'name','fieldtype':'Data','label':'Step name','description':'A short name.'}]}]},"
                + "{'id':'time','label':'Time limit','description':'Optional.','collapsible':true,'collapsed':true,'depends_on':'doc.kind === 1',"
                + "'columns':[{'fields':[{'fieldname':'due','fieldtype':'Select','label':'Due in','depends_on':'doc.name','secret':true}]}]}]}");

        JsonNode filled = ChildTableColumns.fill(form, name -> name.equals("Step") ? child : null);

        JsonNode columns = filled.at("/sections/0/columns/0/fields/0/table_fields");
        assertThat(columns.size()).isEqualTo(2);
        assertThat(columns.get(0).path("description").asString()).isEqualTo("A short name.");
        assertThat(columns.get(0).has("group")).isFalse();
        assertThat(columns.get(1).path("group").path("label").asString()).isEqualTo("Time limit");
        assertThat(columns.get(1).path("group").path("collapsed").asBoolean()).isTrue();
        assertThat(columns.get(1).path("depends_on").asString()).isEqualTo("(doc.kind === 1) && (doc.name)");
        assertThat(columns.get(1).has("secret")).isFalse();
        assertThat(form.at("/sections/0/columns/0/fields/0").has("table_fields")).isFalse();
    }

    @Test
    void aTableThatListsItsColumnsKeepsThem() {
        JsonNode form = json("{'sections':[{'columns':[{'fields':[{'fieldname':'steps','fieldtype':'ChildTable','options':'Step','table_fields':[{'fieldname':'x'}]}]}]}]}");
        assertThat(ChildTableColumns.fill(form, name -> json("{'sections':[]}"))).isSameAs(form);
    }
}
