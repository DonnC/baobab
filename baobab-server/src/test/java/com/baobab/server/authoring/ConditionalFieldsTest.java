package com.baobab.server.authoring;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionalFieldsTest {

    /** Only the open form knows whether these show, so the server does not require them. */
    @Test
    void aRequiredMarkThatDependsOnTheFormIsNotTheServersToCheck() {
        var mapper = JsonMapper.builder().build();
        var contract = new BaobabAuthoringContractFactory(mapper).build("Visit", mapper.readTree("""
                {"name": "Visit", "module": "clinic", "sections": [
                  {"id": "a", "columns": [{"fields": [
                    {"fieldname": "patient", "fieldtype": "Data", "mandatory": true},
                    {"fieldname": "reason", "fieldtype": "Data", "mandatory": true, "depends_on": "doc.urgent"},
                    {"fieldname": "token", "fieldtype": "Data", "mandatory": true, "hidden": true},
                    {"fieldname": "ward", "fieldtype": "Data", "mandatory": true, "mandatory_depends_on": "doc.urgent"}]}]},
                  {"id": "b", "depends_on": "doc.insured", "columns": [{"fields": [
                    {"fieldname": "policy", "fieldtype": "Data", "mandatory": true}]}]}]}
                """), null);
        assertThat(contract.fields()).filteredOn(field -> field.required()).extracting(field -> field.fieldname()).containsExactly("patient");
        assertThat(contract.fields()).hasSize(5);
    }
}
