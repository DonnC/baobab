package com.baobab.core.settings;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One workspace's System Settings, as the framework applies them: what a System Manager chose, already limited by
 * what the server allows. Read it with {@code Baobab.settings()}; never read the System Settings document's fields
 * directly, so they can change without breaking apps.
 *
 * <pre>{@code
 * LocalDate today = Baobab.settings().today();                       // today in the workspace's time zone
 * String due = Baobab.settings().regional().date(invoice.getDueDate()); // "15 Jan 2026" or "15/01/2026"
 * if (Baobab.settings().notice().maintenance()) { ... }             // changes are paused for an upgrade
 * }</pre>
 */
public record BaobabSettings(Regional regional, Security security, Files files, Housekeeping housekeeping, Notice notice) {

    /** Today's date in the workspace's time zone. */
    public LocalDate today() {
        return regional.today();
    }

    /** Dates, times and numbers as the workspace writes them. */
    public record Regional(ZoneId timeZone, String dateFormat, String timeFormat, DayOfWeek firstDayOfWeek,
                           String numberFormat, String currency, int currencyPrecision) {

        /** The Date format choices, as people see them, and the pattern each stands for. */
        public static final Map<String, String> DATE_FORMATS = Map.of(
                "15 Jan 2026", "d MMM yyyy",
                "15/01/2026", "dd/MM/yyyy",
                "01/15/2026", "MM/dd/yyyy",
                "2026-01-15", "yyyy-MM-dd",
                "15.01.2026", "dd.MM.yyyy",
                "15-01-2026", "dd-MM-yyyy");
        public static final String TWELVE_HOUR = "12 hour (2:30 PM)";
        public static final String TWENTY_FOUR_HOUR = "24 hour (14:30)";
        /** The Number format choices: the grouping separator, then the decimal one. */
        public static final Map<String, char[]> NUMBER_FORMATS = Map.of(
                "1,234.56", new char[]{',', '.'},
                "1.234,56", new char[]{'.', ','},
                "1 234,56", new char[]{'\u00a0', ','},
                "1'234.56", new char[]{'\'', '.'});

        /** What a workspace shows before anyone chooses: the server's time zone and the formats Baobab always used. */
        public static Regional defaults() {
            return new Regional(ZoneId.systemDefault(), "15 Jan 2026", TWENTY_FOUR_HOUR, DayOfWeek.MONDAY, "1,234.56", "", 2);
        }

        public LocalDate today() {
            return LocalDate.now(timeZone);
        }

        public boolean twelveHourClock() {
            return TWELVE_HOUR.equals(timeFormat);
        }

        /** The date pattern, such as {@code dd/MM/yyyy}. */
        public String datePattern() {
            return DATE_FORMATS.getOrDefault(dateFormat, "d MMM yyyy");
        }

        /** The time pattern: {@code HH:mm} or {@code h:mm a}. */
        public String timePattern() {
            return twelveHourClock() ? "h:mm a" : "HH:mm";
        }

        public DateTimeFormatter dateFormatter() {
            return DateTimeFormatter.ofPattern(datePattern(), Locale.ENGLISH);
        }

        /** Date and time, in the workspace's time zone when formatting an instant. */
        public DateTimeFormatter dateTimeFormatter() {
            return DateTimeFormatter.ofPattern(datePattern() + " " + timePattern(), Locale.ENGLISH).withZone(timeZone);
        }

        public String date(LocalDate value) {
            return value == null ? "" : value.format(dateFormatter());
        }

        public String dateTime(Instant value) {
            return value == null ? "" : dateTimeFormatter().format(value);
        }

        /** A date and time already in local time, such as a stored Datetime without an offset. */
        public String dateTime(LocalDateTime value) {
            return value == null ? "" : value.format(DateTimeFormatter.ofPattern(datePattern() + " " + timePattern(), Locale.ENGLISH));
        }

        /** The separators the Number format chooses. */
        public DecimalFormatSymbols symbols() {
            char[] chosen = NUMBER_FORMATS.getOrDefault(numberFormat, new char[]{',', '.'});
            DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ENGLISH);
            symbols.setGroupingSeparator(chosen[0]);
            symbols.setDecimalSeparator(chosen[1]);
            return symbols;
        }

        /** A number with exactly {@code places} decimals, grouped: {@code 1,234.50} or {@code 1 234,50}. */
        public String number(BigDecimal value, int places) {
            if (value == null) return "";
            int digits = Math.max(0, Math.min(9, places));
            DecimalFormat format = new DecimalFormat(digits == 0 ? "#,##0" : "#,##0." + "0".repeat(digits), symbols());
            format.setRoundingMode(RoundingMode.HALF_UP);
            return format.format(value);
        }

        /** An amount in the workspace's currency places: {@code 1,234.50}. */
        public String amount(BigDecimal value) {
            return number(value, currencyPrecision);
        }
    }

    /** Sign-in and session limits, never looser than the server's own. */
    public record Security(Duration confirmation, Duration idleTimeout, Duration sessionLifetime, int passwordMinLength,
                           int signInAttempts) {
    }

    /** What people may upload. */
    public record Files(long maxUploadBytes, Set<String> blockedTypes, boolean removeImageLocation) {

        /** Whether a file of this name may not be uploaded, by its last extension, ignoring case. */
        public boolean blocked(String fileName) {
            if (fileName == null) return false;
            int dot = fileName.lastIndexOf('.');
            return dot >= 0 && blockedTypes.contains(fileName.substring(dot + 1).trim().toLowerCase(Locale.ROOT));
        }
    }

    /** How long the framework keeps its own working records. The main workspace's values apply to the whole site. */
    public record Housekeeping(int exceptionLogDays, int finishedJobDays, int failedJobDays, int reportFileDays,
                               int readNotificationDays) {
    }

    /** A message for everyone in Desk, and whether changes are paused for maintenance. */
    public record Notice(Optional<Announcement> announcement, boolean maintenance, String maintenanceMessage) {

        /** The announcement, if it shows at this moment. */
        public Optional<Announcement> showingAt(Instant now) {
            return announcement.filter(value -> value.showingAt(now));
        }
    }

    /** {@code level} is {@code Info} or {@code Warning}; {@code from} and {@code until} may be empty. */
    public record Announcement(String message, String level, Instant from, Instant until) {
        public boolean showingAt(Instant now) {
            return message != null && !message.isBlank() && (from == null || !now.isBefore(from)) && (until == null || now.isBefore(until));
        }
    }
}
