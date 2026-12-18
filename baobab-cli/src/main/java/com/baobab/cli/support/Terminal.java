package com.baobab.cli.support;

import picocli.CommandLine.Help.Ansi;
import picocli.CommandLine.Help.Ansi.IStyle;
import picocli.CommandLine.Help.Ansi.Style;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/** Plain output, coloured by picocli's own rules: only on a terminal, and never with NO_COLOR set. */
public final class Terminal {

    private Terminal() {
    }

    public static void say(String text) {
        System.out.println(text);
    }

    public static void ok(String text) {
        System.out.println(paint(Style.fg_green, text));
    }

    public static void warn(String text) {
        System.out.println(paint(Style.fg_yellow, text));
    }

    public static void error(String text) {
        PrintStream err = System.err;
        err.println(paint(Style.fg_red, "Error: ") + text);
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
        return paint(Style.faint, text);
    }

    private static String paint(IStyle style, String text) {
        return Ansi.AUTO.apply(text, List.of(style)).toString();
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
            say(r == 0 ? paint(Style.bold, line.toString()) : line.toString());
        }
    }
}
