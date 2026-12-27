package com.baobab.core.report;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A report an app computes in its own code, for calculations a query or SQL can't express. Register it as a Spring
 * bean; an administrator then picks it by its title on a Report record's App source, and it runs, exports and
 * notifies like every other report.
 *
 * <pre>{@code
 * @Component
 * class BranchSummary implements BaobabReportSource {
 *     public String key() { return "operations.branch-summary"; }
 *     public String title() { return "Branch activity summary"; }
 *     public List<ReportFilter> filters() {
 *         return List.of(ReportFilter.of("from_date", "From", "Date").asRequired(), ReportFilter.of("branch", "Branch", "Link").options("Branch"));
 *     }
 *     public ReportPage page(Map<String, Object> filters, int offset, int limit) {
 *         var query = Baobab.query("Transaction").groupBy("branch.branch_name").sum("amount", "net")
 *                 .where("posting_date", ">=", filters.get("from_date"));
 *         return new ReportPage(List.of("branch.branch_name", "net"), query.offset(offset).limit(limit).rows(), query.total(), query.totals());
 *     }
 * }
 * }</pre>
 *
 * <p>It runs as the person who asked, so {@code Baobab.query}, {@code Baobab.list} and {@code Baobab.readable} keep
 * to their access. Never read beyond it with system rights unless every reader may see all of it.</p>
 */
public interface BaobabReportSource {

    /** A stable key, such as {@code operations.branch-summary}; saved on the Report record. */
    String key();

    /** The name administrators choose it by. */
    String title();

    /** The fields a person fills in before it runs. */
    default List<ReportFilter> filters() {
        return List.of();
    }

    /** One page of rows for these filter values. {@code limit} is at most 1,000. */
    ReportPage page(Map<String, Object> filters, int offset, int limit);

    /**
     * Every row for an export, in order, a piece at a time; returns how many. Pages through {@link #page} by default;
     * override it to stream, such as with {@code Baobab.query(...).stream(row)}.
     */
    default long stream(Map<String, Object> filters, Consumer<Map<String, Object>> row) {
        long count = 0;
        for (int offset = 0; ; offset += 1000) {
            List<Map<String, Object>> rows = page(filters, offset, 1000).rows();
            rows.forEach(row);
            count += rows.size();
            if (rows.size() < 1000) return count;
        }
    }
}
