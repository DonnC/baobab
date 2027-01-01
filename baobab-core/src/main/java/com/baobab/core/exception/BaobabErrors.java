package com.baobab.core.exception;

import java.util.List;

/** Baobab's own error codes. The first digit is the area. A code is never given another meaning. */
public final class BaobabErrors {
    public static final String PREFIX = "BB";

    public static final ErrorCode WRONG_SIGN_IN = of(10, "WRONG_SIGN_IN", 401, "The username or password is not right.", "Check both and try again, or ask for a new password.");
    public static final ErrorCode SIGNED_OUT = of(11, "SIGNED_OUT", 401, "Nobody is signed in, or the session ended.", "Sign in again.");
    public static final ErrorCode TOO_MANY = of(12, "TOO_MANY", 429, "Too many attempts in a short time.", "Wait a few minutes and try again.");
    public static final ErrorCode SIGN_IN_DOWN = of(13, "SIGN_IN_DOWN", 503, "Signing in does not work right now.", "Try again later. If it goes on, tell support.");
    public static final ErrorCode ACCOUNT_BLOCKED = of(16, "ACCOUNT_BLOCKED", 403, "This account cannot sign in right now.", "The message says why. Ask your IT team if it does not clear.");
    public static final ErrorCode NEW_PASSWORD = of(14, "NEW_PASSWORD", 403, "A new password is needed first.", "Choose a new password to continue.");
    public static final ErrorCode MAINTENANCE = of(18, "MAINTENANCE", 423, "Changes are paused for maintenance.", "Try again when the maintenance message is gone.");
    public static final ErrorCode CONFIRM_FIRST = of(17, "CONFIRM_FIRST", 403, "Confirm it is you first.", "Enter your password on the page that opens, then do it again.");
    public static final ErrorCode LIMIT_REACHED = of(19, "LIMIT_REACHED", 429, "Too many requests in a short time.", "Wait the time given and try again.");
    public static final ErrorCode NEXT_STEP = of(15, "NEXT_STEP", 401, "Signing in needs one more step.", "Enter the code you were sent.");

    public static final ErrorCode NOT_ALLOWED = of(20, "NOT_ALLOWED", 403, "You do not have permission for this.", "Ask an administrator for access.");
    public static final ErrorCode STALE_PAGE = of(21, "STALE_PAGE", 403, "The page is out of date.", "Reload the page and try again.");
    public static final ErrorCode NOT_OFFERED = of(22, "NOT_OFFERED", 501, "This is not available here.", "Another system may look after it. Ask an administrator.");

    public static final ErrorCode INVALID = of(30, "INVALID", 400, "Something is missing or not filled in correctly.", "Correct what the message names and save again.");
    public static final ErrorCode NOT_FOUND = of(31, "NOT_FOUND", 404, "It does not exist, or you may not see it.", "Check the name or link.");
    public static final ErrorCode CHANGED = of(32, "CHANGED", 409, "Someone else changed the record first.", "Load the latest version and make your change again.");
    public static final ErrorCode ALREADY_EXISTS = of(33, "ALREADY_EXISTS", 409, "Another record already has this value.", "Use another value, or open the existing record.");
    public static final ErrorCode KEY_REUSED = of(35, "KEY_REUSED", 422, "This Idempotency-Key was used for a different request.", "Use a new key for each new request; reuse it only to retry the same one.");
    public static final ErrorCode STILL_RUNNING = of(36, "STILL_RUNNING", 409, "The same request is still being handled.", "Wait a moment and send it again with the same key.");
    public static final ErrorCode IN_USE = of(34, "IN_USE", 409, "It is linked to other records.", "Remove or change the records that use it first.");

    public static final ErrorCode FILE_TOO_LARGE = of(40, "FILE_TOO_LARGE", 413, "The file is too large.", "Use a smaller file.");

    public static final ErrorCode JOB_FAILED = of(50, "JOB_FAILED", 500, "A background job failed.", "Open Background Jobs to see why and start it again.");
    public static final ErrorCode JOB_TIMED_OUT = of(51, "JOB_TIMED_OUT", 500, "A background job took too long.", "Start it again, or give it more time.");
    public static final ErrorCode TOOK_TOO_LONG = of(53, "TOOK_TOO_LONG", 504, "It took too long and was stopped.", "Try again. If it goes on, the system it waits for may be slow or down.");
    public static final ErrorCode BUSY = of(54, "BUSY", 503, "The server is too busy to start this now.", "Wait a moment and try again.");
    public static final ErrorCode NOT_SENT = of(52, "NOT_SENT", 502, "A message was not sent.", "Check the address and the notification channel.");

    public static final ErrorCode ASSISTANT_OFF = of(60, "ASSISTANT_OFF", 409, "The assistant is off or not set up.", "An administrator sets it up in AI Settings.");
    public static final ErrorCode ASSISTANT_FAILED = of(61, "ASSISTANT_FAILED", 502, "The assistant could not answer.", "Try again in a moment.");
    public static final ErrorCode ASSISTANT_LIMIT = of(62, "ASSISTANT_LIMIT", 429, "The assistant's limit is used up.", "Try again later, or ask for a higher limit.");

    public static final ErrorCode WORKFLOW_NOT_YOURS = of(70, "WORKFLOW_NOT_YOURS", 403, "You cannot take this action on this request now.", "See who it is waiting for on its Journey tab.");
    public static final ErrorCode WORKFLOW_MOVED = of(71, "WORKFLOW_MOVED", 409, "The request moved on since you opened it.", "Reload to see where it is now.");
    public static final ErrorCode WORKFLOW_REFUSED = of(72, "WORKFLOW_REFUSED", 422, "The workflow refused this action.", "Do what the message asks, then try again.");
    public static final ErrorCode WORKFLOW_LOCKED = of(73, "WORKFLOW_LOCKED", 422, "This field cannot change while the request is in review.", "Ask a reviewer to return it for corrections.");
    public static final ErrorCode BOT_REFUSED = of(75, "BOT_REFUSED", 409, "The bot can't do this now.", "The message says why; check the run's state.");
    public static final ErrorCode WORKFLOW_SETUP = of(74, "WORKFLOW_SETUP", 409, "The workflow is not set up correctly.", "Tell an administrator; the message names the problem.");

    public static final ErrorCode PRINT_FAILED = of(80, "PRINT_FAILED", 500, "The document could not be printed.", "Try again. If it goes on, tell an administrator; the message names the problem.");

    public static final ErrorCode UNEXPECTED = of(90, "UNEXPECTED", 500, "Something went wrong on the server.", "Try again. If it goes on, give support the code and the reference next to it.");
    public static final ErrorCode DATABASE = of(91, "DATABASE", 500, "The database refused or did not answer.", "Try again. If it goes on, give support the code and the reference next to it.");
    public static final ErrorCode SETUP = of(92, "SETUP", 500, "The server is not set up for this.", "Tell an administrator.");
    public static final ErrorCode APP_STEP = of(93, "APP_STEP", 500, "A step of an app failed.", "Give support the code and the reference next to it.");

    public static final ErrorCode UPDATING = of(94, "UPDATING", 503, "Baobab is being updated.", "Wait a moment and try again.");

    public static final List<ErrorCode> ALL = List.of(WRONG_SIGN_IN, SIGNED_OUT, TOO_MANY, SIGN_IN_DOWN, NEW_PASSWORD, NEXT_STEP, ACCOUNT_BLOCKED, CONFIRM_FIRST, MAINTENANCE,
            NOT_ALLOWED, STALE_PAGE, NOT_OFFERED, INVALID, NOT_FOUND, CHANGED, ALREADY_EXISTS, IN_USE, FILE_TOO_LARGE,
            JOB_FAILED, JOB_TIMED_OUT, TOOK_TOO_LONG, BUSY, NOT_SENT, ASSISTANT_OFF, ASSISTANT_FAILED, ASSISTANT_LIMIT,
            WORKFLOW_NOT_YOURS, WORKFLOW_MOVED, WORKFLOW_REFUSED, WORKFLOW_LOCKED, WORKFLOW_SETUP, BOT_REFUSED, PRINT_FAILED, UNEXPECTED, DATABASE, SETUP, APP_STEP, UPDATING);

    private BaobabErrors() {
    }

    /** The code for a refusal that has only an HTTP status, such as Spring's own. */
    public static ErrorCode ofStatus(int status) {
        return switch (status) {
            case 401 -> SIGNED_OUT;
            case 403 -> NOT_ALLOWED;
            case 404 -> NOT_FOUND;
            case 409 -> CHANGED;
            case 413 -> FILE_TOO_LARGE;
            case 429 -> TOO_MANY;
            case 501 -> NOT_OFFERED;
            default -> status >= 500 ? UNEXPECTED : INVALID;
        };
    }

    private static ErrorCode of(int number, String reason, int status, String meaning, String advice) {
        return new ErrorCode(PREFIX + "-" + number, reason, status, meaning, advice);
    }
}
