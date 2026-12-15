package com.baobab.core.mention;

import com.baobab.core.document.BaobabDocument;

import java.util.List;

/**
 * Mentions from app code: {@link com.baobab.core.Baobab#mentions()}. Comments need nothing more than
 * {@link #comment}, and a {@code Comment} saved any other way through its service is checked and tells people too.
 * The other methods give a text of the app's own, such as a review note, the same behaviour.
 *
 * <p>Calls act as the current user; wrap a mention the app itself makes in {@link com.baobab.core.Baobab#asSystem}.</p>
 */
public interface BaobabMentions {

    /** Adds a comment to a saved record and tells the people it mentions. Needs Create on Comment and access to the record. */
    BaobabDocument comment(BaobabDocument record, String text);

    /**
     * Active users matching {@code query}, for a screen that lets someone mention people on this record.
     * Needs the same access as {@link #comment}.
     */
    List<Person> people(BaobabDocument record, String query, int limit);

    /**
     * Checks the mentions {@code after} adds to {@code before} (null for a new text) and returns the text to store,
     * with people under their current names. Refuses someone who is not an active user, and a record the current
     * user may not open.
     */
    String check(String before, String after);

    /**
     * Tells the people {@code after} mentions and {@code before} did not, once the transaction commits. The author,
     * and anyone who cannot open the record, is not told. Returns the emails of those who are.
     */
    List<String> tell(BaobabDocument record, String before, String after);

    /** {@code canOpen} is false for someone who would not be told, because the record is closed to them. */
    record Person(String id, String label, String email, boolean canOpen) {}
}
