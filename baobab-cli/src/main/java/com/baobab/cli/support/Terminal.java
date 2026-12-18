package com.baobab.cli.support;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/** Plain output, with colour only on a real terminal. */
public final class Terminal {

    private static final boolean COLOUR = System.console() != null && System.console().isTerminal()
            && System.getenv("NO_COLOR") == null && !"dumb".equals(System.getenv("TERM"));

    private Terminal() {
    }

    public static void say(String text) {
        System.out.println(text);
    }

    public static void ok(String text) {
        System.out.println(paint("32", text));
    }

    public static void warn(String text) {
        System.out.println(paint("33", text));
    }

    public static void error(String text) {
        PrintStream err = System.err;
        err.println(paint("31", "Error: ") + text);
    }

    /**
     * Asks on a terminal, offering {@code suggestion} when there is one. Without a terminal it takes the suggestion,
     * or stops and names the option that supplies the value.
     */
    public static String ask(String question, String suggestion, String option) {
        boolean hasSuggestion = suggestion != null && !suggestion.isBlank();
        if (!interactive()) {
            if (hasSuggestion) return suggestion;
            throw new com.baobab.core.exception.BaobabValidationException(question + " is needed. No terminal is attached, so pass " + option + ".");
        }
        while (true) {
            String answer = System.console().readLine("%s%s: ", question, hasSuggestion ? " [" + suggestion + "]" : "");
            if (answer == null) throw new com.baobab.core.exception.BaobabValidationException(question + " is needed; pass " + option + ".");
            if (!answer.isBlank()) return answer.strip();
            if (hasSuggestion) return suggestion;
        }
    }

    /** A yes or no question; without a terminal it stops and names the option that answers it. */
    public static boolean confirm(String question, boolean suggestion, String option) {
        if (!interactive()) {
            throw new com.baobab.core.exception.BaobabValidationException(question + " No terminal is attached to answer, so pass " + option + ".");
        }
        String answer = System.console().readLine("%s [%s]: ", question, suggestion ? "Y/n" : "y/N");
        if (answer == null || answer.isBlank()) return suggestion;
        return answer.strip().toLowerCase().startsWith("y");
    }

    public static boolean interactive() {
        return System.console() != null && System.console().isTerminal();
    }

    public static String dim(String text) {
        return paint("2", text);
    }

    private static String paint(String code, String text) {
        return COLOUR ? "\u001b[" + code + "m" + text + "\u001b[0m" : text;
    }

    /** A table with a header row and columns as wide as their longest cell. */
    public static void table(List<String> header, List<List<String>> rows) {
        List<List<String>> all = new ArrayList<>();
        all.add(header);
        all.addAll(rows);
        int[] widths = new int[header.size()];
        for (List<String> row : all) {
            for (int i = 0; i < row.size(); i++) {
                widths[i] = Math.max(widths[i], row.get(i).length());
            }
        }
        for (int r = 0; r < all.size(); r++) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < all.get(r).size(); i++) {
                String cell = all.get(r).get(i);
                line.append(i == all.get(r).size() - 1 ? cell : String.format("%-" + widths[i] + "s  ", cell));
            }
            say(r == 0 ? paint("1", line.toString()) : line.toString());
        }
    }
}
