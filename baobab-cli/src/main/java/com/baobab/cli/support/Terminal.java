package com.baobab.cli.support;

import picocli.CommandLine;
import picocli.CommandLine.Help.Ansi;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Output through the streams picocli gives the command, so tests can capture it, coloured by picocli's own rules:
 * only on a terminal, and never with NO_COLOR set.
 */
public final class Terminal {

    private static final String SLOT = "\u0001";
    private static PrintWriter out = new PrintWriter(System.out, true);
    private static PrintWriter err = new PrintWriter(System.err, true);

    private Terminal() {
    }

    /** Prints to the command line's own streams from now on. */
    public static void use(CommandLine commandLine) {
        out = commandLine.getOut();
        err = commandLine.getErr();
    }

    public static void say(String text) {
        out.println(text);
        out.flush();
    }

    /** Text as it is, without a line break, such as a file a command prints. */
    public static void print(String text) {
        out.print(text);
        out.flush();
    }

    public static void ok(String text) {
        say(paint("green", text));
    }

    public static void warn(String text) {
        say(paint("yellow", text));
    }

    public static void error(String text) {
        err.println(paint("red", "Error: ") + text);
        err.flush();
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
        return paint("faint", text);
    }

    /** picocli's documented markup, with the text kept outside it so it may hold any character. */
    private static String paint(String style, String text) {
        return Ansi.AUTO.string("@|" + style + " " + SLOT + "|@").replace(SLOT, text);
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
            say(r == 0 ? paint("bold", line.toString()) : line.toString());
        }
    }
}
