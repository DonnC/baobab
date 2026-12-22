package com.baobab.core.workflow;

import com.baobab.core.exception.BaobabWorkflowException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDefinitionParserTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final String LOAN = """
            {
              "workflow": "Loan Approval", "document": "Loan Application",
              "applies_when": [["product", "!=", "Staff Loan"]],
              "material_fields": ["amount"],
              "states": [
                {"name": "Draft", "kind": "draft"},
                {"name": "Branch Approval", "kind": "review", "due": "2d", "approvers": {"role": "Branch Manager", "scope": "same-branch"}},
                {"name": "Credit Committee", "kind": "review",
                 "approvers": {"all_of": [{"role": "Credit Committee", "need": 2}, {"role": "Risk Officer"}]}},
                {"name": "Board", "kind": "review", "approvers": {"role": "Board", "need": "51%", "reject_at": "none"}},
                {"name": "Corrections", "kind": "corrections"},
                {"name": "Approved", "kind": "final"},
                {"name": "Rejected", "kind": "final"}
              ],
              "transitions": [
                {"from": "Draft", "action": "Submit", "to": "Branch Approval"},
                {"from": "Branch Approval", "action": "Approve", "to": "Credit Committee"},
                {"from": "Credit Committee", "action": "Approve", "to": "Board", "when": [["amount", ">", 1000000]]},
                {"from": "Credit Committee", "action": "Approve", "to": "Approved"},
                {"from": "Board", "action": "Approve", "to": "Approved"},
                {"from": ["Credit Committee", "Board"], "action": "Return to branch", "to": "Branch Approval", "then": "back_to_returner", "reason": true},
                {"from": ["Branch Approval", "Credit Committee", "Board"], "action": "Return for corrections", "to": "Corrections", "reason": true},
                {"from": "Corrections", "action": "Resubmit", "to": "Branch Approval", "then": "restart"},
                {"from": ["Branch Approval", "Credit Committee", "Board"], "action": "Reject", "to": "Rejected", "reason": true}
              ]
            }
            """;

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    @Test
    void readsAWorkflowFile() {
        WorkflowDefinition loan = WorkflowDefinitionParser.parse(json(LOAN));
        assertThat(loan.first().name()).isEqualTo("Draft");
        assertThat(loan.requireState("Branch Approval").due()).isEqualTo(Duration.ofDays(2));
        assertThat(loan.requireState("Rejected").outcome()).isEqualTo("rejected");
        assertThat(loan.requireState("Board").approvers()).isEqualTo(new Gate.Leaf(Gate.Pool.ROLE, "Board", Gate.Need.percent(51), null, null));
        assertThat(loan.actions("Credit Committee")).containsExactly("Approve", "Return to branch", "Return for corrections", "Reject");
        assertThat(loan.moves("Credit Committee", "Approve")).hasSize(2);
        assertThat(loan.decision("Credit Committee", "Approve")).isEqualTo(WorkflowDefinition.Decision.APPROVE);
        assertThat(loan.decision("Credit Committee", "Reject")).isEqualTo(WorkflowDefinition.Decision.REJECT);
        assertThat(loan.decision("Board", "Return to branch")).isEqualTo(WorkflowDefinition.Decision.RETURN);
        assertThat(loan.decision("Draft", "Submit")).isEqualTo(WorkflowDefinition.Decision.MOVE);
    }

    @Test
    void listsEveryProblemAtOnce() {
        String broken = """
                {"workflow": "Broken", "document": "Loan Application",
                 "states": [{"name": "Review", "kind": "review", "approvers": {"group": "Board"}},
                            {"name": "Lost", "kind": "review", "approvers": {"role": "Board"}},
                            {"name": "Done", "kind": "final", "colour": "green"}],
                 "transitions": [{"from": "Review", "action": "Approve", "to": "Done", "when": [["amount", ">", 5]]},
                                 {"from": "Nowhere", "action": "Go", "to": "Done"}]}
                """;
        assertThatThrownBy(() -> WorkflowDefinitionParser.parse(json(broken)))
                .isInstanceOf(BaobabWorkflowException.class)
                .satisfies(failure -> assertThat(((BaobabWorkflowException) failure).getProblems()).anySatisfy(p -> assertThat(p).contains("first state must have kind \"draft\""))
                        .anySatisfy(p -> assertThat(p).contains("write a committee or group as a role"))
                        .anySatisfy(p -> assertThat(p).contains("unknown key \"colour\""))
                        .anySatisfy(p -> assertThat(p).contains("unknown state \"Nowhere\"")));
    }

    @Test
    void theLastMoveOfAnActionMustAlwaysApply() {
        String gap = LOAN.replace("{\"from\": \"Credit Committee\", \"action\": \"Approve\", \"to\": \"Approved\"},", "");
        assertThatThrownBy(() -> WorkflowDefinitionParser.parse(json(gap))).hasMessageContaining("the last move must have no \"when\"");
    }

    @Test
    void everyStateMustBeReachable() {
        String island = LOAN.replace("{\"name\": \"Approved\", \"kind\": \"final\"},",
                "{\"name\": \"Approved\", \"kind\": \"final\"}, {\"name\": \"Island\", \"kind\": \"final\"},");
        assertThatThrownBy(() -> WorkflowDefinitionParser.parse(json(island))).hasMessageContaining("\"Island\" cannot be reached");
    }

    @Test
    void aSinglePersonCannotHaveACountedNeed() {
        String wrong = LOAN.replace("{\"role\": \"Branch Manager\", \"scope\": \"same-branch\"}", "{\"field\": \"line_manager\", \"need\": \"all\"}");
        assertThatThrownBy(() -> WorkflowDefinitionParser.parse(json(wrong))).hasMessageContaining("needs a role or rule");
    }
}
