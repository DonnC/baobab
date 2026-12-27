package com.baobab.server.report;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    public record RowsRequest(@JsonProperty("filters") Map<String, Object> filters, @JsonProperty("offset") Integer offset,
            @JsonProperty("limit") Integer limit) {
    }

    public record ExportRequest(@JsonProperty("filters") Map<String, Object> filters, @JsonProperty("format") String format) {
    }

    @GetMapping("/sources")
    public Map<String, String> sources() {
        return reports.sources();
    }

    @GetMapping("/{name}/filters")
    public List<ReportFilter> filters(@PathVariable String name) {
        return reports.filters(name);
    }

    @PostMapping("/{name}/rows")
    public ReportPage rows(@PathVariable String name, @RequestBody(required = false) RowsRequest request) {
        RowsRequest body = request == null ? new RowsRequest(null, null, null) : request;
        return reports.page(name, body.filters() == null ? Map.of() : body.filters(),
                body.offset() == null ? 0 : body.offset(), body.limit() == null ? 50 : body.limit());
    }

    @PostMapping("/{name}/export")
    public Map<String, String> export(@PathVariable String name, @RequestBody ExportRequest request) {
        Format format;
        try {
            format = Format.valueOf(String.valueOf(request.format()).trim().toUpperCase(Locale.ROOT).replace("EXCEL", "XLSX"));
        } catch (IllegalArgumentException unknown) {
            throw new BaobabValidationException("format is csv, xlsx or pdf.");
        }
        return Map.of("job", reports.export(name, request.filters() == null ? Map.of() : request.filters(), format));
    }
}
