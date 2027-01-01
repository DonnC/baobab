package com.baobab.server.report;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.core.report.ScheduleDelivery;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/**
 * Reports over REST, for Desk and any client: what the same {@code Baobab.reports()} calls do in Java.
 * <ul>
 *   <li>{@code GET /api/reports/{name}/filters}: the fields to fill in, defaults worked out</li>
 *   <li>{@code POST /api/reports/{name}/rows} {@code {"filters": {...}, "offset": 0, "limit": 50}}: a page</li>
 *   <li>{@code POST /api/reports/{name}/export} {@code {"filters": {...}, "format": "csv|xlsx|pdf"}}: a background job</li>
 *   <li>{@code GET /api/reports/sources}: the app reports registered on this server</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final ReportService reports;
    private final ListExports lists;
    private final ObjectMapper json;

    public ReportController(ReportService reports, ListExports lists, ObjectMapper json) {
        this.reports = reports;
        this.lists = lists;
        this.json = json;
    }

    public record RowsRequest(@JsonProperty("filters") Map<String, Object> filters, @JsonProperty("offset") Integer offset,
            @JsonProperty("limit") Integer limit) {
    }

    public record ExportRequest(@JsonProperty("filters") Map<String, Object> filters, @JsonProperty("format") String format) {
    }

    public record ListExportRequest(@JsonProperty("columns") List<ListExports.Column> columns, @JsonProperty("filters") Object filters,
            @JsonProperty("order_by") String orderBy, @JsonProperty("descending") Boolean descending, @JsonProperty("format") String format) {
    }

    /** Exports a list, with its filters, columns and order, in the background; the file comes in a notification. */
    @PostMapping("/list/{documentType}/export")
    public Map<String, String> exportList(@PathVariable String documentType, @RequestBody ListExportRequest request) {
        String filters = request.filters() == null ? "[]" : request.filters() instanceof String text ? text : json.writeValueAsString(request.filters());
        return Map.of("job", lists.start(documentType, request.columns(), filters, request.orderBy(), Boolean.TRUE.equals(request.descending()),
                format(request.format())));
    }

    @GetMapping("/sources")
    public Map<String, String> sources() {
        return reports.sources();
    }

    /** The fields of a document type the current user may report on, for the report builder. */
    @GetMapping("/fields/{documentType}")
    public List<ReportService.Field> fields(@PathVariable String documentType) {
        return reports.fields(documentType);
    }

    public record PreviewRequest(@JsonProperty("document_type") String documentType, @JsonProperty("query") Object query,
            @JsonProperty("limit") Integer limit) {
    }

    /** The builder's preview: the first rows of a Query report not saved yet, read as the saved report would be. */
    @PostMapping("/preview")
    public ReportPage preview(@RequestBody PreviewRequest request) {
        String query = request.query() == null ? null : request.query() instanceof String text ? text : json.writeValueAsString(request.query());
        return reports.preview(request.documentType(), query, request.limit() == null ? 20 : request.limit());
    }

    /** What the report screen shows before running: title, description, source and filters, nothing else of the definition. */
    @GetMapping("/{name}")
    public ReportService.Summary summary(@PathVariable String name) {
        return reports.summary(name);
    }

    @GetMapping("/{name}/filters")
    public List<ReportFilter> filters(@PathVariable String name) {
        return reports.filters(name);
    }

    @PostMapping("/{name}/rows")
    public ReportPage rows(@PathVariable String name, @RequestBody(required = false) RowsRequest request) {
        RowsRequest body = request == null ? new RowsRequest(null, null, null) : request;
        int offset = body.offset() == null ? 0 : body.offset();
        // Totals and the row count are worked out for the first page only; later pages say only whether more follow.
        return reports.page(name, body.filters() == null ? Map.of() : body.filters(), offset, body.limit() == null ? 50 : body.limit(), offset == 0);
    }

    @PostMapping("/{name}/export")
    public Map<String, String> export(@PathVariable String name, @RequestBody ExportRequest request) {
        return Map.of("job", reports.export(name, request.filters() == null ? Map.of() : request.filters(), format(request.format())));
    }

    /** Runs a report schedule now; the file goes to its people and roles as at a scheduled time. */
    /** Who a schedule's file goes to and its last runs, newest first: the schedule form's Delivery section. */
    @GetMapping("/schedules/{schedule}/delivery")
    public ScheduleDelivery delivery(@PathVariable String schedule,
            @RequestParam(defaultValue = "10") int runs) {
        return reports.delivery(schedule, runs);
    }

    @PostMapping("/schedules/{schedule}/run")
    public Map<String, String> runSchedule(@PathVariable String schedule) {
        return Map.of("job", reports.runSchedule(schedule));
    }

    private static Format format(String format) {
        try {
            return Format.valueOf(String.valueOf(format).trim().toUpperCase(Locale.ROOT).replace("EXCEL", "XLSX"));
        } catch (IllegalArgumentException unknown) {
            throw new BaobabValidationException("format is csv, xlsx or pdf.");
        }
    }
}
