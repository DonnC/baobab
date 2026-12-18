package com.baobab.core.audit;

import com.baobab.core.exception.BaobabValidationException;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Whose or what's timeline, and when. Name a person, a record or both. The last 24 hours unless given. */
public record ActivityQuery(@Nullable String actor, @Nullable String documentType, @Nullable String documentId,
        @Nullable String session, Instant from, Instant to) {
    public static final Duration LONGEST = Duration.ofDays(31);

    public ActivityQuery {
        actor = blankToNull(actor);
        documentType = blankToNull(documentType);
        documentId = blankToNull(documentId);
        session = blankToNull(session);
        to = to == null ? Instant.now() : to;
        from = from == null ? to.minus(Duration.ofDays(1)) : from;
        if (actor == null && documentId == null) {
            throw new BaobabValidationException("Choose a person or a record.");
        }
        if ((documentType == null) != (documentId == null)) {
            throw new BaobabValidationException("A record needs its document type and its id.");
        }
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(LONGEST) > 0) {
            throw new BaobabValidationException("Choose a time range of up to " + LONGEST.toDays() + " days.");
        }
    }

    public static ActivityQuery person(String actor, Instant from, Instant to) {
        return new ActivityQuery(actor, null, null, null, from, to);
    }

    public static ActivityQuery record(String documentType, String documentId, Instant from, Instant to) {
        return new ActivityQuery(null, documentType, documentId, null, from, to);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
