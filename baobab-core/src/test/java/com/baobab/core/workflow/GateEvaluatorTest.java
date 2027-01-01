package com.baobab.core.workflow;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.baobab.core.workflow.GateEvaluator.Outcome.FAILED;
import static com.baobab.core.workflow.GateEvaluator.Outcome.PENDING;
import static com.baobab.core.workflow.GateEvaluator.Outcome.SATISFIED;
import static org.assertj.core.api.Assertions.assertThat;

class GateEvaluatorTest {
    private static final Set<String> COMMITTEE = Set.of("ann", "ben", "cat", "dan", "eve");
    private static final Set<String> RISK = Set.of("eve", "rob");

    /** Role members as a map; open pools check membership live, counted ones also use the snapshot. */
    private static GateEvaluator.People people(Map<String, Set<String>> roles) {
        return new GateEvaluator.People() {
            public boolean member(Gate.Leaf leaf, String user) {
                return roles.getOrDefault(leaf.value(), Set.of()).contains(user);
            }

            public Set<String> snapshot(Gate.Leaf leaf) {
                return roles.getOrDefault(leaf.value(), Set.of());
            }
        };
    }

    private static Gate.Leaf role(String name, Gate.Need need, Integer rejectAt) {
        return new Gate.Leaf(Gate.Pool.ROLE, name, need, rejectAt, null);
    }

    private static GateEvaluator.Outcome outcome(Gate gate, List<String> approve, List<String> reject) {
        return GateEvaluator.evaluate(gate, people(Map.of("Committee", COMMITTEE, "Risk", RISK)), approve, reject).outcome();
    }

    @Test
    void twoOfFiveNeedsTwoApprovals() {
        Gate gate = role("Committee", Gate.Need.of(2), 1);
        assertThat(outcome(gate, List.of(), List.of())).isEqualTo(PENDING);
        assertThat(outcome(gate, List.of("ann"), List.of())).isEqualTo(PENDING);
        assertThat(outcome(gate, List.of("ann", "ben"), List.of())).isEqualTo(SATISFIED);
    }

    @Test
    void oneRejectionIsAVetoByDefault() {
        assertThat(outcome(role("Committee", Gate.Need.of(2), 1), List.of("ann"), List.of("ben"))).isEqualTo(FAILED);
    }

    @Test
    void withoutAVetoItFailsOnlyWhenTwoApprovalsAreOutOfReach() {
        Gate gate = role("Committee", Gate.Need.of(2), null);
        assertThat(outcome(gate, List.of(), List.of("ann", "ben", "cat"))).isEqualTo(PENDING);
        assertThat(outcome(gate, List.of(), List.of("ann", "ben", "cat", "dan"))).isEqualTo(FAILED);
        assertThat(outcome(gate, List.of("dan", "eve"), List.of("ann", "ben", "cat"))).isEqualTo(SATISFIED);
    }

    @Test
    void onePersonCountsOnceAcrossPools() {
        Gate gate = new Gate.AllOf(List.of(role("Committee", Gate.Need.of(2), 1), role("Risk", Gate.Need.ONE, 1)));
        assertThat(outcome(gate, List.of("ann", "eve"), List.of())).isEqualTo(PENDING);
        assertThat(outcome(gate, List.of("ann", "ben", "eve"), List.of())).isEqualTo(SATISFIED);
        assertThat(outcome(gate, List.of("ann", "eve", "rob"), List.of())).isEqualTo(SATISFIED);
    }

    @Test
    void anyOfIsMetByEitherSide() {
        Gate gate = new Gate.AnyOf(List.of(role("Risk", Gate.Need.ONE, 1), role("Committee", Gate.Need.of(2), 1)));
        assertThat(outcome(gate, List.of("rob"), List.of())).isEqualTo(SATISFIED);
        assertThat(outcome(gate, List.of("ann", "ben"), List.of())).isEqualTo(SATISFIED);
        assertThat(outcome(gate, List.of("ann"), List.of("rob"))).isEqualTo(PENDING);
    }

    @Test
    void countedNeedsUseThePeopleWhenTheStepOpened() {
        assertThat(outcome(role("Committee", Gate.Need.percent(51), null), List.of("ann", "ben"), List.of())).isEqualTo(PENDING);
        assertThat(outcome(role("Committee", Gate.Need.percent(51), null), List.of("ann", "ben", "cat"), List.of())).isEqualTo(SATISFIED);
        Gate all = role("Committee", Gate.Need.everyone(), 1);
        assertThat(outcome(all, List.of("ann", "ben", "cat", "dan"), List.of())).isEqualTo(PENDING);
        assertThat(outcome(all, List.of("ann", "ben", "cat", "dan", "eve"), List.of())).isEqualTo(SATISFIED);
        assertThat(outcome(all, List.of("ann", "zed"), List.of())).isEqualTo(PENDING);
    }

    @Test
    void someoneOutsideThePoolChangesNothing() {
        assertThat(outcome(role("Risk", Gate.Need.ONE, 1), List.of("ann"), List.of("ben"))).isEqualTo(PENDING);
    }

    @Test
    void reportsEachLeaf() {
        Gate gate = new Gate.AllOf(List.of(role("Committee", Gate.Need.of(2), 1), role("Risk", Gate.Need.ONE, 1)));
        GateEvaluator.Result result = GateEvaluator.evaluate(gate, people(Map.of("Committee", COMMITTEE, "Risk", RISK)), List.of("ann"), List.of());
        assertThat(result.leaves()).extracting(GateEvaluator.LeafStatus::need).containsExactly(2, 1);
        assertThat(result.leaves()).extracting(GateEvaluator.LeafStatus::approved).containsExactly(1, 0);
    }

    /**
     * A person reassigned into one group takes a place in it: they count toward that group, the group needs as many
     * approvals as before, and the other groups still decide.
     */
    @Test
    void aPersonGivenAPlaceInOneGroupDoesNotDecideTheWholeStep() {
        Gate.Leaf committee = new Gate.Leaf(Gate.Pool.ROLE, "Committee", Gate.Need.everyone(), 1, null);
        Gate.Leaf risk = new Gate.Leaf(Gate.Pool.ROLE, "Risk", Gate.Need.ONE, 1, null);
        Gate gate = new Gate.AllOf(List.of(committee, risk));
        Set<String> seated = Set.of("ann", "ben", "zed");  // zed stands in for an absent member
        GateEvaluator.People people = new GateEvaluator.People() {
            public boolean member(Gate.Leaf leaf, String user) {
                return leaf == committee ? seated.contains(user) : RISK.contains(user);
            }

            public Set<String> snapshot(Gate.Leaf leaf) {
                return leaf == committee ? seated : RISK;
            }

            public int size(Gate.Leaf leaf, Set<String> snapshot) {
                return leaf == committee ? 2 : snapshot.size();
            }
        };
        assertThat(GateEvaluator.evaluate(gate, people, List.of("zed"), List.of()).outcome()).isEqualTo(PENDING);
        assertThat(GateEvaluator.evaluate(gate, people, List.of("zed", "ann"), List.of()).outcome()).isEqualTo(PENDING);
        assertThat(GateEvaluator.evaluate(gate, people, List.of("zed", "ann", "rob"), List.of()).outcome()).isEqualTo(SATISFIED);
    }

    @Test
    void aShareOrAllOfAnEmptyRoleNeedsSomeoneSoTheStepCannotBeDecided() {
        assertThat(Gate.Need.percent(51).required(0)).isEqualTo(1);
        assertThat(Gate.Need.everyone().required(0)).isEqualTo(1);
        assertThat(Gate.Need.percent(51).required(3)).isEqualTo(2);
    }
}
