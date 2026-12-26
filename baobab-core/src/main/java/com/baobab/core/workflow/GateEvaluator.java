package com.baobab.core.workflow;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides whether a gate is met, failed or still open, from the decisions taken so far. Pure and side-effect free:
 * the engine supplies who belongs to each pool, and calls it after every decision.
 *
 * <ul>
 *   <li><b>One person, one count.</b> Someone in two pools fills only one of them, so "2 of the committee and 1 risk
 *       officer" needs three different people. Filling an {@code all_of} is a matching of people to places.</li>
 *   <li><b>Failed</b> means a leaf reached its rejections ({@code reject_at}), or no way through the gate can still get
 *       enough approvals from the people who have not decided.</li>
 *   <li>A pool remembered when the step opened ({@link People#snapshot}) is what counted needs ({@code all}, {@code 51%})
 *       count, and what tells when approvals are out of reach; people added later cannot vote on that step. A pool
 *       without one (a single person, or one too large to remember) is open: anyone who belongs when they decide may
 *       fill it, and it never runs out of people. A counted need without a snapshot fails, so the engine holds the step.</li>
 * </ul>
 */
public final class GateEvaluator {
    /** Most ways through one gate; a workflow file with more is refused when it is published. */
    public static final int MAX_ALTERNATIVES = 64;

    /** Approver lines one step may list; it bounds what a step can remember and read back. */
    public static final int MAX_LEAVES = 10;

    public enum Outcome { SATISFIED, FAILED, PENDING }

    /** Who belongs to each leaf. Implementations apply scopes and exclusions (the maker, earlier approvers). */
    public interface People {
        boolean member(Gate.Leaf leaf, String user);

        /** How many people a counted pool ("all", a share) is out of; people added to stand in do not raise it. */
        default int size(Gate.Leaf leaf, Set<String> snapshot) {
            return snapshot.size();
        }

        /** The pool's people when the step opened; null for an open pool. */
        @Nullable Set<String> snapshot(Gate.Leaf leaf);
    }

    public record LeafStatus(Gate.Leaf leaf, int need, int approved, int rejected, boolean failed) {}

    public record Result(Outcome outcome, List<LeafStatus> leaves) {}

    private GateEvaluator() {
    }

    public static Result evaluate(Gate gate, People people, Collection<String> approvers, Collection<String> rejecters) {
        List<Gate.Leaf> leaves = gate.leaves();
        int size = leaves.size();
        List<Set<String>> snapshots = new ArrayList<>(size);
        int[] need = new int[size];
        boolean[] failed = new boolean[size];
        List<LeafStatus> statuses = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Gate.Leaf leaf = leaves.get(i);
            Set<String> snapshot = people.snapshot(leaf);
            snapshots.add(snapshot);
            boolean unknown = leaf.need().counted() && snapshot == null;
            need[i] = unknown ? 1 : leaf.need().counted() ? leaf.need().required(people.size(leaf, snapshot)) : leaf.need().count();
            int approved = 0;
            int rejected = 0;
            for (String user : approvers) if (member(people, leaf, snapshot, user)) approved++;
            for (String user : rejecters) if (member(people, leaf, snapshot, user)) rejected++;
            failed[i] = unknown || leaf.rejectAt() != null && rejected >= leaf.rejectAt();
            statuses.add(new LeafStatus(leaf, need[i], Math.min(approved, need[i]), rejected, failed[i]));
        }
        List<int[]> alternatives = alternatives(gate, new int[]{0});

        List<String> decided = List.copyOf(new LinkedHashSet<>(approvers));
        for (int[] alternative : alternatives) {
            if (open(alternative, failed) && fills(alternative, need, decided, (i, user) -> member(people, leaves.get(i), snapshots.get(i), user)))
                return new Result(Outcome.SATISFIED, statuses);
        }

        // Could the people who have not decided yet still get it through?
        Set<String> undecided = new LinkedHashSet<>();
        for (int i = 0; i < size; i++) {
            if (snapshots.get(i) != null) undecided.addAll(snapshots.get(i));
        }
        undecided.removeAll(approvers);
        undecided.removeAll(rejecters);
        List<String> candidates = new ArrayList<>(decided);
        candidates.addAll(undecided);
        for (int i = 0; i < size; i++) {
            if (snapshots.get(i) == null) for (int k = 0; k < need[i]; k++) candidates.add(placeholder(i, k));
        }
        for (int[] alternative : alternatives) {
            if (open(alternative, failed) && fills(alternative, need, candidates, (i, user) -> user.startsWith("\u0000")
                    ? user.startsWith(placeholder(i, -1)) : member(people, leaves.get(i), snapshots.get(i), user)))
                return new Result(Outcome.PENDING, statuses);
        }
        return new Result(Outcome.FAILED, statuses);
    }

    private static boolean member(People people, Gate.Leaf leaf, @Nullable Set<String> snapshot, String user) {
        return (snapshot == null || snapshot.contains(user)) && people.member(leaf, user);
    }

    /** A stand-in for someone who may still join an open pool; it belongs to leaf {@code i} only. */
    private static String placeholder(int leaf, int k) {
        return "\u0000" + leaf + ":" + (k < 0 ? "" : k);
    }

    private static boolean open(int[] alternative, boolean[] failed) {
        for (int leaf : alternative) if (failed[leaf]) return false;
        return true;
    }

    private interface Fits {
        boolean test(int leaf, String user);
    }

    /** Whether the users can fill every place of the alternative's leaves, each user once (augmenting paths). */
    private static boolean fills(int[] alternative, int[] need, List<String> users, Fits fits) {
        List<Integer> places = new ArrayList<>();
        for (int leaf : alternative) for (int k = 0; k < need[leaf]; k++) places.add(leaf);
        if (places.isEmpty()) return true;
        if (users.size() < places.size()) return false;
        int[] holder = new int[places.size()];
        Arrays.fill(holder, -1);
        int filled = 0;
        for (int u = 0; u < users.size() && filled < places.size(); u++) {
            if (augment(u, users, places, holder, new boolean[places.size()], fits)) filled++;
        }
        return filled == places.size();
    }

    private static boolean augment(int u, List<String> users, List<Integer> places, int[] holder, boolean[] seen, Fits fits) {
        for (int p = 0; p < places.size(); p++) {
            if (seen[p] || !fits.test(places.get(p), users.get(u))) continue;
            seen[p] = true;
            if (holder[p] < 0 || augment(holder[p], users, places, holder, seen, fits)) {
                holder[p] = u;
                return true;
            }
        }
        return false;
    }

    /** Each way through the gate, as the leaf positions that must all be met. */
    static List<int[]> alternatives(Gate gate, int[] next) {
        return switch (gate) {
            case Gate.Leaf ignored -> List.<int[]>of(new int[]{next[0]++});
            case Gate.AnyOf any -> {
                List<int[]> all = new ArrayList<>();
                for (Gate child : any.gates()) all.addAll(alternatives(child, next));
                yield all;
            }
            case Gate.AllOf allOf -> {
                List<int[]> combined = List.<int[]>of(new int[0]);
                for (Gate child : allOf.gates()) {
                    List<int[]> options = alternatives(child, next);
                    List<int[]> product = new ArrayList<>();
                    for (int[] left : combined)
                        for (int[] right : options) {
                            int[] both = Arrays.copyOf(left, left.length + right.length);
                            System.arraycopy(right, 0, both, left.length, right.length);
                            product.add(both);
                            if (product.size() > MAX_ALTERNATIVES) throw new IllegalArgumentException("too many ways through the approvers");
                        }
                    combined = product;
                }
                yield combined;
            }
        };
    }

    /** How many ways through the gate there are; the publish check refuses more than {@link #MAX_ALTERNATIVES}. */
    public static int countAlternatives(Gate gate) {
        return alternatives(gate, new int[]{0}).size();
    }
}
