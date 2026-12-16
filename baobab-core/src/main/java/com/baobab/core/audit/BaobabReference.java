package com.baobab.core.audit;

import com.baobab.core.utils.BaobabConstants;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Short references people can read out, and support can search for.
 *
 * <ul>
 * <li>{@code REQ-261216-7K4M2QXP}: one request, with its UTC date.</li>
 * <li>{@code JOB-261216-7K4M2QXP}: one run of a background job.</li>
 * <li>{@code ISS-9F3A21C7}: one failure, the same each time it happens.</li>
 * </ul>
 *
 * The letters I, L, O and U are never used.
 */
public final class BaobabReference {
    public static final String REQUEST = "REQ";
    public static final String JOB = "JOB";
    public static final String ISSUE = "ISS";

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int RANDOM_LENGTH = 8;
    private static final int ISSUE_LENGTH = 8;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern RUN = Pattern.compile("\\b(REQ|JOB)[- ]?(\\d{6})[- ]?([0-9A-Z]{8})\\b");
    private static final Pattern FAILURE = Pattern.compile("\\bISS[- ]?([0-9A-F]{8})\\b");

    private BaobabReference() {
    }

    /** A new reference for one request. */
    public static String request() {
        return next(REQUEST);
    }

    /** A new reference for one run of a background job. */
    public static String job() {
        return next(JOB);
    }

    /** The reference of the running request or job, to show to the person it concerns. */
    public static Optional<String> current() {
        return AuditExecutionContext.current().map(state -> state.requestId)
                .or(() -> Optional.ofNullable(MDC.get(BaobabConstants.Logging.MDC_REQUEST_ID)).filter(id -> !id.isBlank()));
    }

    /** The reference of a failure, from the fingerprint its log entries share. */
    public static String issue(String fingerprint) {
        return ISSUE + "-" + fingerprint.substring(0, Math.min(ISSUE_LENGTH, fingerprint.length())).toUpperCase(Locale.ROOT);
    }

    /** The reference in a text, such as a pasted error message, written the standard way. */
    public static Optional<String> find(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String upper = text.toUpperCase(Locale.ROOT);
        Matcher run = RUN.matcher(upper);
        if (run.find()) {
            // The letters left out of references are usually misread digits.
            String code = run.group(3).replace('O', '0').replace('I', '1').replace('L', '1');
            return Optional.of(run.group(1) + "-" + run.group(2) + "-" + code);
        }
        Matcher failure = FAILURE.matcher(upper);
        return failure.find() ? Optional.of(ISSUE + "-" + failure.group(1)) : Optional.empty();
    }

    private static String next(String kind) {
        StringBuilder code = new StringBuilder(kind).append('-').append(LocalDate.now(ZoneOffset.UTC).format(DAY)).append('-');
        for (int index = 0; index < RANDOM_LENGTH; index++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
