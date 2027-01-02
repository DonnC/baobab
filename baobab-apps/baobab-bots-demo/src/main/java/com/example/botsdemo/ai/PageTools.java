package com.example.botsdemo.ai;

import com.microsoft.playwright.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * What the model may do on one browser page, given to it as tools: look at the page, fill a field, click a button.
 * Spring AI runs the loop; these methods keep it safe. The model never sees a secret (it writes {@code {{password}}},
 * filled in here), acts only on elements it can see, and is stopped after {@code maxMoves}. Each move is kept as a
 * line and passed to {@code afterMove}, such as to keep a screenshot.
 */
public class PageTools {
    /** Visible fields and buttons with an id; a password only says whether it is filled. */
    private static final String ELEMENTS = """
            () => [...document.querySelectorAll('input[id], button[id], select[id], textarea[id]')]
              .filter(e => e.offsetParent !== null && !e.disabled)
              .map(e => {
                const kind = e.tagName === 'BUTTON' ? 'button' : e.type === 'password' ? 'password' : 'field';
                const label = (e.labels && e.labels[0] ? e.labels[0].innerText : e.innerText || e.placeholder || '').trim();
                const value = kind === 'button' ? '' : kind === 'password' ? (e.value ? '(filled)' : '') : e.value;
                return '- ' + kind + ' id=' + e.id + (label ? ' "' + label + '"' : '') + (value ? ' value="' + value + '"' : '');
              }).join('\\n')""";

    private final Page page;
    private final Map<String, String> secrets;
    private final int maxMoves;
    private final BiConsumer<Integer, String> afterMove;
    private final List<String> moves = new ArrayList<>();

    public PageTools(Page page, Map<String, String> secrets, int maxMoves, BiConsumer<Integer, String> afterMove) {
        this.page = page;
        this.secrets = Map.copyOf(secrets);
        this.maxMoves = maxMoves;
        this.afterMove = afterMove;
    }

    @Tool(description = "Shows the page as a person sees it: its fields and buttons with their ids, then its text.")
    public String look() {
        String text = page.innerText("body");
        return "Fields and buttons:\n" + page.evaluate(ELEMENTS) + "\n\nText:\n" + (text.length() > 4000 ? text.substring(0, 4000) : text);
    }

    @Tool(description = "Types a value into the field with this id. Write secrets as placeholders, such as {{password}}.")
    public String fill(@ToolParam(description = "The field's id, from look") String id, @ToolParam(description = "What to type") String value) {
        return move("fill " + id + " = \"" + value + "\"", id, false, () -> page.fill("#" + id, withSecrets(value)));
    }

    @Tool(description = "Clicks the button with this id.")
    public String click(@ToolParam(description = "The button's id, from look") String id) {
        return move("click " + id, id, true, () -> page.click("#" + id));
    }

    /** Each move as a line, with secrets left as placeholders. */
    public List<String> moves() {
        return List.copyOf(moves);
    }

    private String move(String line, String id, boolean button, Runnable action) {
        if (moves.size() >= maxMoves) return "Stop: the limit of " + maxMoves + " moves is reached.";
        String problem = problem(id, button);
        if (problem != null) {
            moves.add(line + " (refused: " + problem + ")");
            return "Not done: " + problem + ". Use look to see the page.";
        }
        action.run();
        moves.add(line);
        afterMove.accept(moves.size(), line);
        return "Done. Use look to see the page now.";
    }

    /** Why this element can't be used, or null: it must be on the page, visible, and a button only for a click. */
    private String problem(String id, boolean button) {
        if (id == null || !id.matches("[A-Za-z][\\w-]*")) return "no such element";
        var element = page.locator("#" + id);
        if (element.count() != 1 || !element.isVisible()) return "no visible " + id + " on the page";
        boolean isButton = "button".equals(element.evaluate("e => e.tagName.toLowerCase()"));
        if (button && !isButton) return id + " is not a button";
        if (!button && isButton) return id + " is a button";
        return null;
    }

    private String withSecrets(String value) {
        String filled = value == null ? "" : value;
        for (var secret : secrets.entrySet()) filled = filled.replace("{{" + secret.getKey() + "}}", secret.getValue());
        return filled;
    }
}
