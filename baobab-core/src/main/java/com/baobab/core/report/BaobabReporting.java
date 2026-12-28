package com.baobab.core.report;

import java.util.List;
import java.util.Map;

/**
 * Runs saved reports (Report records) for the current user: a page to look at, or a full export as a background job
 * that tells them, in their Baobab inbox and any other channel set up, when the file is ready. Use
 * {@code Baobab.reports()}.
 */
public interface BaobabReporting {

    /** CSV, Excel or PDF. */
    enum Format { CSV, XLSX, PDF }

    /** The fields to fill in before the report runs, with their defaults worked out ({@code @today}, {@code @me}). */
    List<ReportFilter> filters(String report);

    /**
     * One page of rows for these filter values; {@code limit} is at most 1,000. The count and totals over every row
     * come with the first page ({@code offset == 0}); later pages say only whether more rows follow.
     */
    default ReportPage page(String report, Map<String, Object> filters, int offset, int limit) {
        return page(report, filters, offset, limit, offset == 0);
    }

    /** One page, counting every row and working out totals only when {@code counted} is true. */
    ReportPage page(String report, Map<String, Object> filters, int offset, int limit, boolean counted);

    /** Starts an export as a background job and returns the job's name; the person is notified when it's ready. */
    String export(String report, Map<String, Object> filters, Format format);

    /**
     * Runs a report schedule now, as a background job, and returns the job's name. The file is made as the person who
     * last saved the schedule and sent to its people and roles; the caller needs the right to change report schedules.
     */
    String runSchedule(String schedule);

    /**
     * Who a report schedule's file goes to (the Report sent rules that send it) and its last {@code runs} runs, newest
     * first, at most 50. The caller must be able to read the schedule; rules are listed only to someone who may read
     * Notification Rules, and a run's file only to someone who may open it.
     */
    ScheduleDelivery delivery(String schedule, int runs);

    /** The app reports registered on this server, as {@code key → title}, for the App source. */
    Map<String, String> sources();
}
