package com.example.botsdemo.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Lets a model work a page towards a goal, one checked move at a time. The model sees the page's visible fields,
 * buttons and text, never a secret: it types placeholders such as {@code {{password}}}, which the pilot fills in.
 * Every move is checked before it runs (a known action, an id that is on the page now), the model's "done" is only
 * believed when {@code reached} agrees with the page, and it stops after {@code maxMoves}.
 */
public class PagePilot {
    private static final Set<String> ACTIONS = Set.of("fill", "click", "done", "give_up");

    /** How it ended: whether the goal was reached, a reason when not, and each move as a line for the run's record. */
    public record Outcome(boolean reached, String reason, List<String> moves) {}

    private final Decider decider;
    private final Map<String, String> secrets;
    private final int maxMoves;

    public PagePilot(Decider decider, Map<String, String> secrets, int maxMoves) {
        this.decider = decider;
        this.secrets = Map.copyOf(secrets);
        this.maxMoves = maxMoves;
    }

    /** Works {@code screen} towards {@code goal}; {@code afterMove} gets each move's line and the screen, for screenshots. */
    public Outcome fly(Screen screen, String goal, Predicate<Screen> reached, MoveListener afterMove) {
        List<String> moves = new ArrayList<>();
        for (int move = 1; move <= maxMoves; move++) {
            List<Screen.Element> elements = screen.elements();
            PageAction action = decider.next(goal, describe(elements, screen.text()), String.join("\n", moves));
            String line = move + ". " + summary(action);
            String refused = refusal(action, elements);
            if (refused != null) {
                moves.add(line + " — not done: " + refused);
            } else if ("give_up".equals(action.action())) {
                moves.add(line);
                return new Outcome(false, "The model gave up: " + action.reason(), moves);
            } else if ("done".equals(action.action())) {
                if (reached.test(screen)) {
                    moves.add(line);
                    return new Outcome(true, null, moves);
                }
                moves.add(line + " — not done: the page doesn't show the goal reached yet");
            } else {
                if ("fill".equals(action.action())) screen.fill(action.target(), withSecrets(action.value()));
                else screen.click(action.target());
                moves.add(line);
            }
            afterMove.moved(move, moves.getLast(), screen);
        }
        return new Outcome(false, "Not reached in " + maxMoves + " moves.", moves);
    }

    /** Called after each move, such as to keep a screenshot. */
    @FunctionalInterface
    public interface MoveListener {
        void moved(int move, String line, Screen screen);
    }

    /** Why a move can't run, or null when it can. */
    static String refusal(PageAction action, List<Screen.Element> elements) {
        if (action == null || action.action() == null || !ACTIONS.contains(action.action())) return "unknown action";
        if (!"fill".equals(action.action()) && !"click".equals(action.action())) return null;
        Screen.Element target = elements.stream().filter(e -> e.id().equals(action.target())).findFirst().orElse(null);
        if (target == null) return "no " + action.target() + " on the page";
        if ("click".equals(action.action()) && !"button".equals(target.kind())) return action.target() + " is not a button";
        if ("fill".equals(action.action()) && "button".equals(target.kind())) return action.target() + " is a button";
        return null;
    }

    private String withSecrets(String value) {
        String filled = value == null ? "" : value;
        for (var secret : secrets.entrySet()) filled = filled.replace("{{" + secret.getKey() + "}}", secret.getValue());
        return filled;
    }

    /** The page as the model sees it: one line per field or button, then the visible text. */
    static String describe(List<Screen.Element> elements, String text) {
        String controls = elements.stream()
                .map(e -> "- " + e.kind() + " id=" + e.id() + (e.label().isBlank() ? "" : " label=\"" + e.label() + "\"")
                        + (e.value().isBlank() ? "" : " value=\"" + e.value() + "\""))
                .collect(Collectors.joining("\n"));
        return "Fields and buttons:\n" + (controls.isBlank() ? "(none)" : controls) + "\n\nText:\n" + text;
    }

    /** A move as a line, with secrets left as placeholders. */
    private static String summary(PageAction action) {
        if (action == null) return "no answer";
        String what = action.action() + (action.target() == null || action.target().isBlank() ? "" : " " + action.target())
                + ("fill".equals(action.action()) ? " = \"" + action.value() + "\"" : "");
        return what + (action.reason() == null || action.reason().isBlank() ? "" : " (" + action.reason() + ")");
    }
}
