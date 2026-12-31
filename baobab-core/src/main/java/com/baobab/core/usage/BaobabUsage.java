package com.baobab.core.usage;

import com.baobab.core.shared.Ranked;
import java.util.List;

/**
 * How Desk is used in this workspace, counted in the shared store at a fixed, small cost: who signed in, which
 * document types people open, and each person's own most-opened types.
 *
 * <pre>{@code
 * BaobabUsage.SignIns people = Baobab.usage().signIns();        // today, last 7 days, last 30 days
 * List<Ranked> popular = Baobab.usage().mostOpened(10);           // document types, most opened first
 * List<Ranked> mine = Baobab.usage().myMostOpened(8);             // the signed-in person's own
 * }</pre>
 *
 * Sign-ins are counted from {@link com.baobab.core.security.BaobabSignInEvent} (people, not programs), each person
 * once a day; counts are estimates within about 1%. Opening a list or record in Desk counts as opening its type.
 * {@link #signIns()} and {@link #mostOpened(int)} are for System Managers of the workspace.
 */
public interface BaobabUsage {
    /** People who signed in: today, in the last 7 days and in the last 30 days, in the workspace's time zone. */
    record SignIns(long today, long lastWeek, long lastMonth) { }

    SignIns signIns();

    /** The document types people open most in this workspace, at most {@code count} (up to 50). */
    List<Ranked> mostOpened(int count);

    /** The document types the signed-in person opens most, at most {@code count} (up to 50). */
    List<Ranked> myMostOpened(int count);

    /** Counts one opening of {@code documentType} by the signed-in person. */
    void opened(String documentType);

    /**
     * People who opened this record in the last 7 days, each once, for document types with Track Views; -1 for other
     * types. Needs read access to the record.
     */
    long seenThisWeek(String documentType, String name);
}
