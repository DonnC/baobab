package com.baobab.core.audit;

import com.baobab.core.utils.BaobabConstants;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Six characters that find one request or one run of a background job, such as {@code 7K4M2Q}, short enough to read
 * out. It always has a digit and a letter, and never I, L, O or U. Two moments far apart may share one.
 *
 * <p>{@link #issue} names a failure instead: {@code ISS-9F3A21C7} is the same each time it happens.</p>
 */
public final class BaobabReference {
    public static final String ISSUE = "ISS";

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int LENGTH = 6;
    private static final int ISSUE_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern MOMENT = Pattern.compile("(?<![0-9A-Z-])(?=[A-Z]*[0-9])(?=[0-9]*[A-Z])[0-9A-Z]{6}(?![0-9A-Z-])");
    private static final Pattern FAILURE = Pattern.compile("\\bISS[- ]?([0-9A-F]{8})\\b");

    private BaobabReference() {
    }

    /** A new reference for one request or job run. */
    public static String next() {
        while (true) {
            StringBuilder code = new StringBuilder(LENGTH);
            for (int index = 0; index < LENGTH; index++) {
                code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            if (code.chars().anyMatch(Character::isDigit) && code.chars().anyMatch(Character::isLetter)) {
                return code.toString();
            }
        }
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
        Matcher failure = FAILURE.matcher(upper);
        if (failure.find()) {
            return Optional.of(ISSUE + "-" + failure.group(1));
        }
        Matcher moment = MOMENT.matcher(upper);
        // The letters left out of references are usually misread digits.
        return moment.find() ? Optional.of(moment.group().replace('O', '0').replace('I', '1').replace('L', '1')) : Optional.empty();
    }
}
