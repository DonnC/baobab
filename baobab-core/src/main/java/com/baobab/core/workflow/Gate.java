package com.baobab.core.workflow;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Who must approve a review state, and how many. A gate is a {@link Leaf} (one pool of people) or {@link AllOf} /
 * {@link AnyOf} of other gates. Written in a workflow file as {@code approvers}.
 */
public sealed interface Gate {

    /** Where a leaf's people come from. */
    enum Pool {
        /** Users holding a role. A committee or group is a role. */
        ROLE,
        /** One user, by email. */
        USER,
        /** The user named in a Link-to-User field of the record, such as {@code line_manager}. */
        FIELD,
        /** The users an app's {@link WorkflowApprovers} bean returns for the record. */
        RULE,
        /**
         * A person's superior: {@code maker} for the person who submitted it, or a Link-to-User field for the person it
         * names. Found by a {@link WorkflowSuperiors} bean; by default the user's Reports To.
         */
        MANAGER
    }

    /** How many approvals a leaf needs: a count, everyone, or a percentage of the people in the pool when the step opened. */
    record Need(int count, boolean all, int percent) {
        public static final Need ONE = new Need(1, false, 0);

        public static Need of(int count) {
            return new Need(count, false, 0);
        }

        public static Need everyone() {
            return new Need(0, true, 0);
        }

        public static Need percent(int percent) {
            return new Need(0, false, percent);
        }

        /** True when the need depends on how many people the pool holds, so the step remembers them when it opens. */
        public boolean counted() {
            return all || percent > 0;
        }

        /**
         * Approvals needed when {@code members} people were in the pool. "All" or a share of nobody still needs one
         * person, so an empty role (everyone left or was disabled) leaves the step with nobody who can decide, rather
         * than needing nobody.
         */
        public int required(int members) {
            if (all) return Math.max(1, members);
            if (percent > 0) return Math.max(1, (int) Math.ceil(members * percent / 100.0));
            return count;
        }

        @Override
        public String toString() {
            return all ? "all" : percent > 0 ? percent + "%" : Integer.toString(count);
        }
    }

    /**
     * One pool of people. {@code rejectAt} is how many rejections fail it: 1 by default (a veto), or null for "none",
     * when it fails only once it can no longer reach its approvals. {@code scope} names an app {@link WorkflowScope}.
     */
    record Leaf(Pool pool, String value, Need need, @Nullable Integer rejectAt, @Nullable String scope) implements Gate {
        /** The key My approvals indexes: {@code role:Credit Committee} or {@code user:ann@example.com}. */
        public String poolKey() {
            return pool.name().toLowerCase() + ":" + value;
        }

        /** How it reads to a person: "2 of Credit Committee". */
        public String describe() {
            return describe(java.util.function.UnaryOperator.identity(), java.util.function.UnaryOperator.identity());
        }

        /** As {@link #describe()}, with people and approver rules named by the caller (a user's name, a rule's label). */
        public String describe(java.util.function.UnaryOperator<String> userName, java.util.function.UnaryOperator<String> ruleLabel) {
            String who = switch (pool) {
                case ROLE -> value;
                case USER -> userName.apply(value);
                case FIELD -> "the " + value.replace('_', ' ');
                case RULE -> ruleLabel.apply(value);
                case MANAGER -> "maker".equals(value) ? "the maker's manager" : "the manager of the " + value.replace('_', ' ');
            };
            return (need.all() ? "all of " : need.percent() > 0 ? need.percent() + "% of " : need.count() == 1 ? "" : need.count() + " of ") + who;
        }
    }

    record AllOf(List<Gate> gates) implements Gate {
        public AllOf {
            gates = List.copyOf(gates);
        }
    }

    record AnyOf(List<Gate> gates) implements Gate {
        public AnyOf {
            gates = List.copyOf(gates);
        }
    }

    /** Every leaf of the gate, in the order written. */
    default List<Leaf> leaves() {
        return switch (this) {
            case Leaf leaf -> List.of(leaf);
            case AllOf all -> all.gates().stream().flatMap(gate -> gate.leaves().stream()).toList();
            case AnyOf any -> any.gates().stream().flatMap(gate -> gate.leaves().stream()).toList();
        };
    }
}
