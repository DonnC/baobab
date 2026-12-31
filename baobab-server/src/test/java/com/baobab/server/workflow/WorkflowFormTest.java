package com.baobab.server.workflow;

import com.baobab.core.utils.BaobabJsonUtils;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowFormTest {
    private static final String DESIGN = """
            {"name": "Loan", "metadata": {"track_changes": false},
             "sections": [{"id": "main", "columns": [{"id": "c", "fields": [
               {"id": "a", "fieldname": "amount", "fieldtype": "Float"},
               {"id": "s", "fieldname": "workflow_state", "fieldtype": "Data"}]}]}]}""";

    private final WorkflowCatalog catalog = mock(WorkflowCatalog.class);
    private final WorkflowForm form = new WorkflowForm(catalog);

    @Test
    void showsTheApprovalSectionFirstAndLocked() {
        when(catalog.stateField("Loan")).thenReturn(Optional.of("workflow_state"));
        JsonNode shown = form.present("Loan", BaobabJsonUtils.fromJson(DESIGN, JsonNode.class));
        assertEquals("baobab_workflow", shown.path("sections").get(0).path("id").asString());
        assertTrue(shown.path("sections").get(0).path("locked").asBoolean());
        assertTrue(shown.path("sections").get(0).path("hidden").asBoolean(), "people see the banner, not the section");
        JsonNode inBuilder = form.presentToBuilder("Loan", BaobabJsonUtils.fromJson(DESIGN, JsonNode.class));
        assertFalse(inBuilder.path("sections").get(0).path("hidden").asBoolean(), "designers see the state field");
        assertTrue(shown.path("metadata").path("track_changes").asBoolean());
        assertEquals(1, shown.path("sections").get(1).path("columns").get(0).path("fields").size(), "the state field is only in its section");
    }

    @Test
    void aSavedDesignLeavesTheWorkflowPartsOut() {
        when(catalog.stateField("Loan")).thenReturn(Optional.of("workflow_state"));
        JsonNode shown = form.present("Loan", BaobabJsonUtils.fromJson(DESIGN, JsonNode.class));
        JsonNode saved = form.strip("Loan", shown);
        assertEquals(1, saved.path("sections").size());
        assertFalse(saved.toString().contains("workflow_state"));
    }

    @Test
    void theFormsOwnButtonSaysSaveSoThereIsOneSubmit() {
        when(catalog.stateField("Loan")).thenReturn(Optional.of("workflow_state"));
        JsonNode shown = form.present("Loan", BaobabJsonUtils.fromJson(DESIGN, JsonNode.class));
        assertEquals("Save", shown.at("/actions/submit/label").asString());
    }

    @Test
    void leavesOtherDocumentsAlone() {
        when(catalog.stateField("Note")).thenReturn(Optional.empty());
        JsonNode design = BaobabJsonUtils.fromJson(DESIGN, JsonNode.class);
        assertSame(design, form.present("Note", design));
    }
}
