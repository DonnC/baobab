package com.baobab.server.workflow;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.workflow.WorkflowDefinitionParser;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowEditorTest {
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final WorkflowEditor editor = new WorkflowEditor(mapper);

    private static final List<Map<String, Object>> STEPS = List.of(
            Map.of("step_name", "Draft", "kind", "Draft"),
            Map.of("step_name", "Committee", "kind", "Review", "combine", "All agree", "due", "5 days", "remind_before", "1 day",
                    "escalate_to", "manager:maker", "overdue_action", "Return for corrections"),
            Map.of("step_name", "Board", "kind", "Review"),
            Map.of("step_name", "Corrections", "kind", "Corrections"),
            Map.of("step_name", "Approved", "kind", "Final", "outcome", "Approved"),
            Map.of("step_name", "Rejected", "kind", "Final", "outcome", "Rejected"));
    private static final List<Map<String, Object>> APPROVERS = List.of(
            Map.of("step", "Committee", "who", "role:Credit Committee", "how_many", "2"),
            Map.of("step", "Committee", "who", "role:Risk Officer"),
            Map.of("step", "Board", "who", "role:Board", "how_many", "51%", "count_rejections", true));
    private static final List<Map<String, Object>> MOVES = List.of(
            Map.of("from_steps", "Draft", "action", "Submit", "to_step", "Committee"),
            Map.of("from_steps", "Committee", "action", "Approve", "to_step", "Board", "when_field", "amount", "when_operator", ">", "when_value", "1000000"),
            Map.of("from_steps", "Committee", "action", "Approve", "to_step", "Approved"),
            Map.of("from_steps", "Board", "action", "Approve", "to_step", "Approved"),
            Map.of("from_steps", List.of("Committee", "Board"), "action", "Return for corrections", "to_step", "Corrections", "needs_reason", true),
            Map.of("from_steps", "Corrections", "action", "Resubmit", "to_step", "Committee", "after", "Start approval again"),
            Map.of("from_steps", List.of("Committee", "Board"), "action", "Reject", "to_step", "Rejected", "needs_reason", true),
            Map.of("from_steps", "Draft", "action", "Cancel", "to_step", "Rejected", "only_maker", true));

    @Test
    void tablesCompileToAValidDefinitionAndBack() {
        JsonNode definition = editor.compile("Loan Approval", "Loan", "Loans over a limit", STEPS, APPROVERS, MOVES, null, java.util.function.UnaryOperator.identity());

        WorkflowDefinitionParser.parse(definition);
        JsonNode committee = definition.path("states").get(1);
        assertThat(committee.path("approvers").path("all_of").get(0).path("need").asInt()).isEqualTo(2);
        assertThat(committee.path("approvers").path("all_of").get(1).has("need")).isFalse();
        assertThat(definition.path("states").get(2).path("approvers").path("reject_at").asString()).isEqualTo("none");
        assertThat(definition.path("transitions").get(1).path("when").get(0).get(2).asInt()).isEqualTo(1000000);
        assertThat(definition.path("transitions").get(4).path("from").size()).isEqualTo(2);
        assertThat(definition.path("states").get(0).path("editable_by").asString()).isEqualTo("maker");
        assertThat(committee.path("on_overdue").path("escalate_to").path("manager").asString()).isEqualTo("maker");
        assertThat(committee.path("on_overdue").path("action").asString()).isEqualTo("Return for corrections");
        assertThat(committee.path("remind_before").asString()).isEqualTo("1d");
        assertThat(committee.path("due").asString()).isEqualTo("5d");
        assertThat(definition.path("transitions").get(7).path("by").asString()).isEqualTo("maker");

        WorkflowEditor.Tables tables = editor.decompile(definition, java.util.function.UnaryOperator.identity());
        assertThat(tables.unsupported()).isEmpty();
        JsonNode again = editor.compile("Loan Approval", "Loan", "Loans over a limit", tables.steps(), tables.approvers(), tables.moves(), definition, java.util.function.UnaryOperator.identity());
        assertThat(again).isEqualTo(definition);
        String words = WorkflowEditor.describe(definition);
        assertThat(words)
                .contains("Committee: waits for 2 of the Credit Committee and one Risk Officer to decide within 5 days (with a reminder 1 day before).")
                .contains("If nobody decides in time, Baobab lets the manager of the person who started it decide alone and presses Return for corrections on its own.")
                .contains("When enough approvers approve and Amount is more than 1,000,000, it moves to Board.")
                .contains("When an approver presses Return for corrections, giving a reason, it goes back to Corrections for changes.")
                .contains("When the person who started it presses Resubmit, it goes back to Committee, and approval starts again.")
                .contains("When an approver presses Reject, giving a reason, it ends as Rejected.")
                .contains("Check: Board has no due time, so nobody is reminded when it waits.")
                .doesNotContain("Cancel on Draft does not ask for a reason");
    }

    @Test
    void rowsNamingUnknownStepsAreRefusedByLine() {
        assertThatThrownBy(() -> editor.compile("W", "Loan", "", STEPS,
                List.of(Map.of("step", "Commitee", "who", "role:X"), Map.of("step", "Draft", "who", "role:X")), MOVES, null, java.util.function.UnaryOperator.identity()))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("Approvers line 1: \"Commitee\" is not a step")
                .hasMessageContaining("Approvers line 2: \"Draft\" is not a Review step");
    }

    @Test
    void jsonTheTablesCannotShowIsNamed() throws Exception {
        JsonNode definition = mapper.readTree("""
                {"workflow":"W","document":"Loan","states":[{"name":"Draft","kind":"draft","editable_by":"maker"},
                 {"name":"Review","kind":"review","approvers":{"any_of":[{"all_of":[{"role":"A"},{"role":"B"}]},{"role":"C","scope":"branch"}]}},
                 {"name":"Done","kind":"final", "outcome": "approved"}],
                 "transitions":[{"from":"Draft","action":"Submit","to":"Review","when":"loans.ready"},{"from":"Review","action":"Approve","to":"Done"}]}""");
        assertThat(editor.decompile(definition, java.util.function.UnaryOperator.identity()).unsupported())
                .containsExactly("\"Review\" nests approver groups");
        // A draft anyone may submit cannot become a guided one, which only offers the person who started it.
        ((tools.jackson.databind.node.ObjectNode) definition.path("states").get(0)).remove("editable_by");
        assertThat(editor.decompile(definition, java.util.function.UnaryOperator.identity()).unsupported())
                .contains("\"Draft\" may be submitted by anyone who may edit the record, not only the person who started it");
    }

    @Test
    void anOverdueStepCanBePassedToOneNamedPersonAndBack() {
        List<Map<String, Object>> steps = List.of(
                Map.of("step_name", "Draft", "kind", "Draft"),
                Map.of("step_name", "Review", "kind", "Review", "due", "2 days", "escalate_person", "user-7"),
                Map.of("step_name", "Approved", "kind", "Final", "outcome", "Approved"),
                Map.of("step_name", "Rejected", "kind", "Final", "outcome", "Rejected"));
        List<Map<String, Object>> approvers = List.of(Map.of("step", "Review", "who", "role:Lead"));
        List<Map<String, Object>> moves = List.of(
                Map.of("from_steps", "Draft", "action", "Submit", "to_step", "Review"),
                Map.of("from_steps", "Review", "action", "Approve", "to_step", "Approved"),
                Map.of("from_steps", "Review", "action", "Reject", "to_step", "Rejected", "needs_reason", true));
        JsonNode definition = editor.compile("Sign-off", "Project", "", steps, approvers, moves, null, id -> id.equals("user-7") ? "ann@example.com" : id);

        WorkflowDefinitionParser.parse(definition);
        assertThat(definition.path("states").get(1).path("on_overdue").path("escalate_to").path("user").asString()).isEqualTo("ann@example.com");
        WorkflowEditor.Tables tables = editor.decompile(definition, email -> email.equals("ann@example.com") ? "user-7" : email);
        assertThat(tables.steps().get(1).path("escalate_person").asString()).isEqualTo("user-7");
        assertThat(tables.steps().get(1).has("escalate_to")).isFalse();
    }

    @Test
    void thePickersAndTheStoredValueStayInStep() {
        Map<String, Object> picked = new java.util.HashMap<>(Map.of("who_type", "Manager", "who_manager", "maker", "who_role", "Lead", "person", "u1"));
        WorkflowEditor.sortChoice(picked, "who", "person", "who");
        assertThat(picked.get("who")).isEqualTo("manager:maker");
        assertThat(picked.get("person")).isNull();
        assertThat(picked.get("who_role")).isNull();

        Map<String, Object> sent = new java.util.HashMap<>(Map.of("escalate_to", "field:owner"));
        WorkflowEditor.sortChoice(sent, "escalate_to", "escalate_person", "escalate");
        assertThat(sent.get("escalate_type")).isEqualTo("Field on the request");
        assertThat(sent.get("escalate_field")).isEqualTo("owner");

        Map<String, Object> person = new java.util.HashMap<>(Map.of("person", "u1"));
        WorkflowEditor.sortChoice(person, "who", "person", "who");
        assertThat(person.get("who_type")).isEqualTo("Person");
    }

    @Test
    void thenOnAButtonThatDoesNotSendBackIsFlagged() {
        JsonNode definition = JsonMapper.builder().build().readTree("""
                {"workflow": "W", "document": "D",
                 "states": [{"name": "Draft", "kind": "draft"}, {"name": "Review", "kind": "review", "due": "1d", "approvers": {"role": "R"}},
                            {"name": "Clarify", "kind": "corrections"}, {"name": "Done", "kind": "final", "outcome": "approved"}],
                 "transitions": [{"from": "Draft", "action": "Submit", "to": "Review"},
                                 {"from": "Review", "action": "Approve", "to": "Done"},
                                 {"from": "Review", "action": "Ask", "to": "Clarify", "reason": true},
                                 {"from": "Clarify", "action": "Answer", "to": "Review", "then": "back_to_returner"}]}
                """);
        assertThat(WorkflowWords.warnings(definition)).anySatisfy(warning -> assertThat(warning.message()).contains("\"Then\" on Answer does nothing"));
    }

    @Test
    void scopesConditionsRulesChecksAndEndingsRoundTrip() {
        List<Map<String, Object>> approvers = List.of(
                Map.of("step", "Committee", "who", "role:Credit Committee", "how_many", "2", "scope", "same-branch"),
                Map.of("step", "Committee", "who", "role:Risk Officer"),
                Map.of("step", "Board", "who", "role:Board"));
        List<Map<String, Object>> moves = List.of(
                Map.of("from_steps", "Draft", "action", "Submit", "to_step", "Committee", "check_rule", "budget-left"),
                Map.of("from_steps", "Committee", "action", "Approve", "to_step", "Board", "when_field", "amount", "when_operator", ">",
                        "when_value", "1000000", "when_field_2", "currency", "when_operator_2", "=", "when_value_2", "USD"),
                Map.of("from_steps", "Committee", "action", "Approve", "to_step", "Board", "when_rule", "sanctioned"),
                Map.of("from_steps", "Committee", "action", "Approve", "to_step", "Approved"),
                Map.of("from_steps", "Board", "action", "Approve", "to_step", "Approved"),
                Map.of("from_steps", List.of("Committee", "Board"), "action", "Return for corrections", "to_step", "Corrections", "needs_reason", true),
                Map.of("from_steps", "Corrections", "action", "Resubmit", "to_step", "Committee"),
                Map.of("from_steps", List.of("Committee", "Board"), "action", "Reject", "to_step", "Rejected", "needs_reason", true));
        JsonNode definition = editor.compile("Loan Approval", "Loan", "", STEPS, approvers, moves, null, java.util.function.UnaryOperator.identity());

        WorkflowDefinitionParser.parse(definition);
        assertThat(definition.path("states").get(4).path("outcome").asString()).isEqualTo("approved");
        assertThat(definition.path("states").get(5).path("outcome").asString()).isEqualTo("rejected");
        assertThat(definition.path("states").get(1).path("approvers").path("all_of").get(0).path("scope").asString()).isEqualTo("same-branch");
        assertThat(definition.path("transitions").get(0).path("check").asString()).isEqualTo("budget-left");
        assertThat(definition.path("transitions").get(1).path("when").size()).isEqualTo(2);
        assertThat(definition.path("transitions").get(1).path("when").get(1).get(2).asString()).isEqualTo("USD");
        assertThat(definition.path("transitions").get(2).path("when").asString()).isEqualTo("sanctioned");

        WorkflowEditor.Tables tables = editor.decompile(definition, java.util.function.UnaryOperator.identity());
        assertThat(tables.unsupported()).isEmpty();
        JsonNode again = editor.compile("Loan Approval", "Loan", "", tables.steps(), tables.approvers(), tables.moves(), definition, java.util.function.UnaryOperator.identity());
        assertThat(again).isEqualTo(definition);
    }

    @Test
    void anEndStepWithoutEndsAsIsNamedAndARuleWithFieldConditionsIsRefused() {
        List<Map<String, Object>> steps = List.of(Map.of("step_name", "Draft", "kind", "Draft"), Map.of("step_name", "Done", "kind", "Final"));
        List<Map<String, Object>> plain = List.of(Map.of("from_steps", "Draft", "action", "Submit", "to_step", "Done"));
        assertThatThrownBy(() -> WorkflowDefinitionParser.parse(editor.compile("X", "Loan", "", steps, List.of(), plain, null,
                java.util.function.UnaryOperator.identity()))).hasMessageContaining("say how it ends");
        List<Map<String, Object>> moves = List.of(Map.of("from_steps", "Draft", "action", "Submit", "to_step", "Done",
                "when_field", "amount", "when_operator", ">", "when_value", "5", "when_rule", "sanctioned"));
        assertThatThrownBy(() -> editor.compile("X", "Loan", "", steps, List.of(), moves, null, java.util.function.UnaryOperator.identity()))
                .hasMessageContaining("choose one");
    }

    @Test
    void numbersReadAsWrittenAndAStepWithNobodyChosenSaysSo() throws Exception {
        JsonNode definition = mapper.readTree("""
                {"workflow":"W","document":"Loan","states":[{"name":"Draft","kind":"draft"},
                 {"name":"Review","kind":"review","approvers":{}},
                 {"name":"Done","kind":"final","outcome":"approved"}],
                 "transitions":[{"from":"Draft","action":"Submit","to":"Review"},
                  {"from":"Review","action":"Approve","to":"Done","when":[["amount",">",5E+3],["rate","<",12.50]]},
                  {"from":"Review","action":"Approve","to":"Done"}]}""");
        String words = WorkflowEditor.describe(definition);
        assertThat(words).contains("Amount is more than 5,000").contains("12.5").doesNotContain("E+").doesNotContain("When a approves")
                .contains("waits for approvers not chosen yet").contains("When the approvers approve");
    }

    @Test
    void problemsReadInTheWordsOfTheEditor() {
        assertThat(WorkflowWords.plain("state \"Review\": a review state needs \"approvers\""))
                .isEqualTo("Step \"Review\": choose who decides under Approved by");
        assertThat(WorkflowWords.plain("\"Review → Approve\": a move without \"when\" hides the ones after it"))
                .isEqualTo("The \"Approve\" button on step \"Review\": a row with no condition comes before other rows, so they never apply; put it last");
        assertThat(WorkflowWords.plain("move 3 (Approve): \"to\" names an unknown state \"\""))
                .isEqualTo("Button \"Approve\" (row 3 of Buttons): choose the step it goes to");
        assertThat(WorkflowWords.plain("state \"HR\" cannot be reached from \"Draft\""))
                .isEqualTo("Step \"HR\" has no button leading to it from \"Draft\"");
        assertThat(WorkflowWords.plain("times must look like 30m")).isEqualTo("times must look like 30m");
    }

    @Test
    void aButtonBeingMadeSaysWhatItStillNeeds() {
        tools.jackson.databind.JsonNode definition = com.baobab.core.utils.BaobabJsonUtils.fromJson("""
                {"workflow": "W", "document": "Project",
                 "states": [{"name": "Draft", "kind": "draft"}, {"name": "Review", "kind": "review", "approvers": {"role": "Lead"}},
                            {"name": "Done", "kind": "final", "outcome": "approved"}],
                 "transitions": [{"from": ["Draft"], "to": "Review", "action": "Submit"}, {"from": ["Review"], "to": "", "action": ""}]}
                """, tools.jackson.databind.JsonNode.class);
        String words = WorkflowWords.steps(definition).toString();
        assertThat(words).contains("A new button: give it a name and choose the step it goes to.").doesNotContain("()");
    }
}
