package com.baobab.core.notification;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import com.baobab.core.document.BaobabDocument;

import java.util.List;

/**
 * Adds a recipient kind, such as "team" or "approvers". Register it as a Spring bean; {@link Recipient#kind()} picks it.
 * It runs in the sender's transaction and workspace, as the system.
 */
@NullMarked
public interface BaobabRecipientResolver {
    String kind();

    /** The people {@code value} means. {@code document} is the notification's document, or null. */
    List<ResolvedRecipient> resolve(String value, @Nullable BaobabDocument document);
}
