package com.baobab.core.exception;

import java.util.regex.Pattern;

/**
 * A short code people can read out, such as {@code BB-32}. It keeps its meaning for good.
 *
 * <p>An app declares its own with its own prefix in an {@link ErrorCodeCatalog} and throws them:</p>
 * <pre>{@code
 * static final ErrorCode OVER_LIMIT = new ErrorCode("LOAN-10", "OVER_LIMIT", 409,
 *         "The amount is above the customer's limit.", "Lower it, or ask a manager to raise the limit.");
 *
 * throw OVER_LIMIT.failure("This customer may borrow up to 10,000.");
 * }</pre>
 *
 * @param code two to six capital letters, a dash and two digits
 * @param reason a stable word for programs
 * @param status the HTTP status it answers with
 * @param meaning what happened, in a sentence
 * @param advice what the person can do
 */
public record ErrorCode(String code, String reason, int status, String meaning, String advice) {
    private static final Pattern FORMAT = Pattern.compile("[A-Z]{2,6}-\\d{2}");

    public ErrorCode {
        if (code == null || !FORMAT.matcher(code).matches()) {
            throw new BaobabConfigurationException("An error code is two to six capital letters, a dash and two digits, such as LOAN-10: " + code);
        }
        if (reason == null || reason.isBlank() || meaning == null || meaning.isBlank() || status < 400 || status > 599) {
            throw new BaobabConfigurationException("Error code " + code + " needs a reason, a meaning and a 4xx or 5xx status");
        }
        advice = advice == null ? "" : advice;
    }

    public String prefix() {
        return code.substring(0, code.indexOf('-'));
    }

    /** An exception with this code; {@code message} is what the person sees. */
    public BaobabCodedException failure(String message) {
        return new BaobabCodedException(this, message, null);
    }

    public BaobabCodedException failure(String message, Throwable cause) {
        return new BaobabCodedException(this, message, cause);
    }
}
