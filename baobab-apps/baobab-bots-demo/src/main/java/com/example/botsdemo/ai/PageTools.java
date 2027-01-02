package com.example.botsdemo.ai;

import java.nio.charset.StandardCharsets;
import com.baobab.core.bot.BotRun;
import com.baobab.core.Baobab;
import com.microsoft.playwright.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Lets the workspace's AI work one browser page towards a goal, written once for every AI bot:
 *
 * <pre>{@code
 * PageTools.work(run, page, "Sign in with {{user}} and {{password}}, then register Acme", site.secrets());
 * }</pre>
 *
 * The model gets three tools, look, fill and click, and Spring AI runs the loop. The tools keep it safe: the model never
 * sees a secret (it types {@code {{password}}}, filled in here), acts only on elements it can see, and stops after
 * {@value #MAX_MOVES} moves. Each move is kept on the run with a screenshot, with its progress, and the list of moves
 * as {@code ai-moves.txt}. Tokens count towards the Run as user's and the workspace's AI limits.
 */
public class PageTools {
    /** Moves before the model is stopped; refused moves count too. */
    public static final int MAX_MOVES = 12;
    private static final String RULES = """
            You operate a web page for a back-office bot. Use look first and after every move.
            Use only ids that look shows. Type secrets exactly as the placeholders you are given.
            Stop when the page shows the goal is reached, or when you can't reach it; then say which in one line.""";

    /** Works {@code page} towards {@code goal}; returns the model's last line. Read the result from the page, not from it. */
    public static String work(BotRun run, Page page, String goal, Map<String, String> secrets) {
        PageTools tools = new PageTools(page, secrets, MAX_MOVES, (move, line) -> {
            run.progress(move, MAX_MOVES);
            run.attach("move-" + move + ".png", page.screenshot());
        });
        String answer = Baobab.ai().client().prompt().system(RULES).user(goal).tools(tools).call().content();
        run.attach("ai-moves.txt", (String.join("\n", tools.moves()) + "\n\nModel: " + answer).getBytes(StandardCharsets.UTF_8));
        return answer;
    }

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
