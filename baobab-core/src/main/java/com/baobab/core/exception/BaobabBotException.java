package com.baobab.core.exception;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Thrown by a bot's code to say how its run should stop, or by Baobab when a bot can't do what was asked.
 *
 * <pre>
 * throw BaobabBotException.tryLater("The bank's system is running end of day", Duration.ofMinutes(30));
 * throw BaobabBotException.needsPerson("Login refused 3 times; the account may be locked");
 * </pre>
 *
 * Any other exception from a step fails the run once the step's tries are used up.
 */
public class BaobabBotException extends BaobabException {

    public enum Reason {
        /** Not possible now: the run waits and tries the same step again later. Finished steps stay done. */
        TRY_LATER,
        /** A person must look: the run goes to Needs checking, with no retries. */
        NEEDS_PERSON,
        /** The bot or run can't do what was asked, such as stopping a finished run. */
        REFUSED
    }

    private final Reason reason;
    private final @Nullable Duration after;

    private BaobabBotException(Reason reason, String message, @Nullable Duration after) {
        super(message);
        this.reason = reason;
        this.after = after;
    }

    /** Try the same step again later, backing off: 1 minute, 5, 15, then every hour. */
    public static BaobabBotException tryLater(String reason) {
        return new BaobabBotException(Reason.TRY_LATER, reason, null);
    }

    /** Try the same step again after {@code after}. */
    public static BaobabBotException tryLater(String reason, Duration after) {
        return new BaobabBotException(Reason.TRY_LATER, reason, after);
    }

    public static BaobabBotException needsPerson(String reason) {
        return new BaobabBotException(Reason.NEEDS_PERSON, reason, null);
    }

    public static BaobabBotException refused(String message) {
        return new BaobabBotException(Reason.REFUSED, message, null);
    }

    public Reason getReason() {
        return reason;
    }

    /** For {@link Reason#TRY_LATER}: when to try again, or null for the usual back-off. */
    public @Nullable Duration after() {
        return after;
    }

    @Override
    public int getStatusCode() {
        return 409;
    }

    @Override
    public String getStatusReason() {
        return "Conflict";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.BOT_REFUSED;
    }

    @Override
    public String getErrorReason() {
        return reason.name();
    }
}
