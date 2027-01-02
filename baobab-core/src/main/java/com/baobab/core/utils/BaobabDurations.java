package com.baobab.core.utils;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duration fields store whole seconds. These read and write them the way Desk does: {@code 1d 2h 30m}, {@code 90m},
 * {@code 45s}, {@code 1h30}, {@code 1:30} (hours and minutes), or a plain number of minutes.
 *
 * <pre>{@code
 * long seconds = BaobabDurations.parse("1h 30m").orElseThrow(); // 5400
 * String shown = BaobabDurations.format(5400);                   // "1h 30m"
 * }</pre>
 */
public final class BaobabDurations {
    private static final Pattern MINUTES = Pattern.compile("\\d+(\\.\\d+)?");
    private static final Pattern CLOCK = Pattern.compile("(\\d+):([0-5]?\\d)(?::([0-5]?\\d))?");
    private static final Pattern PART = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([dhms])?");
    private static final String[] UNITS = {"d", "h", "m", "s"};
    private static final long[] SIZES = {86_400, 3_600, 60, 1};

    private BaobabDurations() {
    }

    /** Seconds from what people type, or empty when it can't be read. */
    public static Optional<Long> parse(String text) {
        String typed = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        if (typed.isEmpty()) return Optional.empty();
        if (MINUTES.matcher(typed).matches()) return Optional.of(Math.round(Double.parseDouble(typed) * 60));
        Matcher clock = CLOCK.matcher(typed);
        if (clock.matches()) {
            long seconds = Long.parseLong(clock.group(1)) * 3_600 + Long.parseLong(clock.group(2)) * 60;
            return Optional.of(seconds + (clock.group(3) == null ? 0 : Long.parseLong(clock.group(3))));
        }
        Matcher part = PART.matcher(typed);
        double seconds = 0;
        int at = 0;
        String previous = "";
        while (part.find()) {
            if (!typed.substring(at, part.start()).isBlank()) return Optional.empty();
            String unit = part.group(2);
            // A number with no unit after hours means minutes (1h30), after minutes seconds.
            long size = unit != null ? SIZES[indexOf(unit)] : previous.equals("h") ? 60 : previous.equals("m") ? 1 : -1;
            if (size < 0) return Optional.empty();
            seconds += Double.parseDouble(part.group(1)) * size;
            previous = unit == null ? "" : unit;
            at = part.end();
        }
        return at > 0 && typed.substring(at).isBlank() ? Optional.of(Math.round(seconds)) : Optional.empty();
    }

    /** Seconds as {@code 1d 2h 30m}; seconds show only when there are some under a minute. Empty for no value. */
    public static String format(Object seconds) {
        if (seconds == null || String.valueOf(seconds).isBlank()) return "";
        long value;
        try {
            value = Math.round(Double.parseDouble(String.valueOf(seconds).trim()));
        } catch (NumberFormatException notANumber) {
            return String.valueOf(seconds);
        }
        if (value == 0) return "0m";
        long left = Math.abs(value);
        StringBuilder text = new StringBuilder(value < 0 ? "-" : "");
        for (int i = 0; i < UNITS.length; i++) {
            long amount = left / SIZES[i];
            left -= amount * SIZES[i];
            if (amount > 0) text.append(text.length() > (value < 0 ? 1 : 0) ? " " : "").append(amount).append(UNITS[i]);
        }
        return text.toString();
    }

    private static int indexOf(String unit) {
        for (int i = 0; i < UNITS.length; i++) if (UNITS[i].equals(unit)) return i;
        return -1;
    }
}
