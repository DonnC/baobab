package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Filters written in code take a value in any usual form, such as a linked record's id as text, on every database. */
// Its own context: Baobab.* calls go to the newest one, so a context shared with another test may not be it.
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.test.context=code-filters")
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CodeFiltersIntegrationTest {

    @Autowired private BaobabDB db;
    @Autowired private BResourceRegistry registry;
    @Autowired private GenericDocumentService documents;

    private BaobabDocument project;
    private BaobabDocument task;
    private UUID assignee;

    @BeforeEach
    void aTaskInAProject() {
        TenantContext.setCurrent(TenantContext.system("default"));
        assignee = UUID.randomUUID();
        project = Baobab.create("Project", Map.of("project_name", "Filters " + UUID.randomUUID(), "status", "Active"));
        task = Baobab.create("Task", Map.of("subject", "Filtered", "project", project.getId().toString(), "due_date", "2026-12-20"));
        Baobab.create("Task", Map.of("subject", "In no project"));
    }

    @AfterEach
    void removeThem() {
        for (String subject : List.of("Filtered", "In no project")) {
            documents.getList("Task", List.of(new FilterCriterion("subject", SqlFilterOperator.EQ, subject)), 10, 0)
                    .forEach(left -> documents.delete(left));
        }
        documents.delete((GenericDocument) documents.getDocument("Project", project.getName()).orElseThrow());
        TenantContext.clear();
    }

    @Test
    void aLinkTakesAnIdAsTextOrAsAUuid() {
        assertThat(ids("project", SqlFilterOperator.EQ, project.getId().toString())).containsExactly(task.getId());
        assertThat(ids("project", SqlFilterOperator.EQ, project.getId())).containsExactly(task.getId());
        assertThat(ids("project", SqlFilterOperator.IN, List.of(project.getId().toString(), UUID.randomUUID().toString())))
                .containsExactly(task.getId());
        assertThat(Baobab.list("Task", Map.of("project", project.getId().toString()), 10))
                .extracting(BaobabDocument::getId).containsExactly(task.getId());
    }

    @Test
    void theRecordIdAndRelatedFieldsDoToo() {
        assertThat(ids("id", SqlFilterOperator.EQ, task.getId().toString())).containsExactly(task.getId());
        assertThat(ids("project.id", SqlFilterOperator.EQ, project.getId().toString())).containsExactly(task.getId());
        assertThat(ids("project.task", SqlFilterOperator.EQ, UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void countsAgreeWithLists() {
        var definition = registry.getRequired("Task");
        var filters = List.of(new FilterCriterion("project", SqlFilterOperator.EQ, project.getId().toString()));
        assertThat(db.count(definition, filters)).isEqualTo(1);
        assertThat(db.countMatching(definition, filters)).isEqualTo(1);
    }

    @Test
    void textDatesAndUuidsInTextFieldsMatch() {
        var inProject = new FilterCriterion("project", SqlFilterOperator.EQ, project.getId());
        assertThat(records(inProject, new FilterCriterion("due_date", SqlFilterOperator.GTE, "2026-12-20"))).hasSize(1);
        assertThat(records(inProject, new FilterCriterion("due_date", SqlFilterOperator.LT, "2026-12-20"))).isEmpty();
        assertThat(records(inProject, new FilterCriterion("docstatus", SqlFilterOperator.EQ, "0"))).hasSize(1);
        assertThat(records(inProject, new FilterCriterion("subject", SqlFilterOperator.EQ, assignee))).isEmpty();
        assertThat(records(inProject, new FilterCriterion("assigned_to", SqlFilterOperator.EQ, assignee))).isEmpty();
    }

    @Test
    void aValueTheFieldCannotHoldIsNamed() {
        assertThatThrownBy(() -> ids("project", SqlFilterOperator.EQ, "PRJ-1"))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("PRJ-1").hasMessageContaining("Project");
    }

    private List<UUID> ids(String field, SqlFilterOperator operator, Object value) {
        return records(new FilterCriterion(field, operator, value)).stream().map(BaobabDocument::getId).toList();
    }

    private List<BaobabDocument> records(FilterCriterion... filters) {
        return documents.getList("Task", List.of(filters), 10, 0).stream()
                .map(BaobabDocument.class::cast).toList();
    }
}
