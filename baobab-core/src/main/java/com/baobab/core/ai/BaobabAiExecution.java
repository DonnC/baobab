package com.baobab.core.ai;

import com.baobab.core.exception.BaobabPermissionDeniedException;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Marks work the Desk assistant started, on the thread that runs it: its tools, and the services, validations and
 * synchronous hooks they call.
 *
 * <p>Code that reaches outside Baobab (a vendor, a payment or core banking system, email or SMS) should refuse while
 * the assistant is acting, so a chat can never trigger it:</p>
 *
 * <pre>{@code
 * BaobabAiExecution.refuse("send payments to the bank");
 * bank.post(payment);
 * }</pre>
 *
 * <p>The mark does not follow work to other threads, such as after-commit hooks or background jobs. Those see the
 * audit source {@code assistant} on the triggering event instead.</p>
 */
public final class BaobabAiExecution {
    private static final String REFUSAL = "The assistant may not ";

    private static final ThreadLocal<String> CONVERSATION = new ThreadLocal<>();

    private BaobabAiExecution() {
    }

    /** Whether the assistant is acting on this thread. */
    public static boolean isActive() {
        return CONVERSATION.get() != null;
    }

    /** The conversation the assistant is acting for, if it is. */
    public static Optional<String> conversation() {
        return Optional.ofNullable(CONVERSATION.get());
    }

    /** Throws when the assistant is acting; {@code what} completes "The assistant may not …". */
    public static void refuse(String what) {
        if (isActive()) throw denied(what);
    }

    /** The refusal itself, for code that already knows the assistant is acting, such as its own tools. */
    public static BaobabPermissionDeniedException denied(String what) {
        return new BaobabPermissionDeniedException(REFUSAL + what + ".");
    }

    /** Whether {@code failure} is one of these refusals, which the assistant records as a blocked attempt. */
    public static boolean isRefusal(Throwable failure) {
        return failure instanceof BaobabPermissionDeniedException && failure.getMessage() != null
                && failure.getMessage().startsWith(REFUSAL);
    }

    /** Runs {@code work} marked as the assistant's, for {@code conversation}. Framework use. */
    public static <T> T run(String conversation, Supplier<T> work) {
        String previous = CONVERSATION.get();
        CONVERSATION.set(conversation == null ? "" : conversation);
        try {
            return work.get();
        } finally {
            if (previous == null) CONVERSATION.remove();
            else CONVERSATION.set(previous);
        }
    }
}
