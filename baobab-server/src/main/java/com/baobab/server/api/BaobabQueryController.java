package com.baobab.server.api;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code POST /api/query/{documentType}}: the same query {@code Baobab.query(...)} runs in Java, for Desk, portals and
 * other systems, with the caller's permissions, record limits and hidden fields applied.
 *
 * <pre>{@code
 * {"columns": [{"expression": "customer.region"}, {"as": "invoiced", "expression": "total", "aggregate": "sum"},
 *              {"as": "invoices", "aggregate": "count"}],
 *  "filters": [["status", "=", "Submitted"]], "group_by": ["customer.region"],
 *  "order_by": [{"column": "invoiced", "descending": true}], "limit": 50, "offset": 0, "total": true, "totals": true}
 * }</pre>
 *
 * <p>{@code filters} are the list filters ({@code [field, operator, value]}, with {@code @me} and {@code @today}).
 * The answer is {@code {"rows": [...]}}, with {@code "total"} (rows across all pages) and {@code "totals"} (the
 * totalled columns over every matching record) when asked for.</p>
 */
@RestController
@RequestMapping("/api/query")
public class BaobabQueryController {
    private final BaobabQueries queries;
    private final BaobabListFilters listFilters;
    private final ObjectMapper objectMapper;
    private final com.baobab.server.report.ReportService reports;

    public BaobabQueryController(BaobabQueries queries, BaobabListFilters listFilters, ObjectMapper objectMapper,
            com.baobab.server.report.ReportService reports) {
        this.reports = reports;
        this.queries = queries;
        this.listFilters = listFilters;
        this.objectMapper = objectMapper;
    }

    /** A query request's body. */
    public record Request(@JsonProperty("columns") List<BaobabQuery.Column> columns, @JsonProperty("filters") JsonNode filters,
            @JsonProperty("group_by") List<String> groupBy, @JsonProperty("order_by") List<BaobabQuery.Order> orderBy,
            @JsonProperty("limit") Integer limit, @JsonProperty("offset") Integer offset,
            @JsonProperty("total") Boolean total, @JsonProperty("totals") Boolean totals) {
    }

    @PostMapping("/{documentType}")
    public Map<String, Object> run(@PathVariable String documentType, @RequestBody Request request) {
        int limit = request.limit() == null ? BaobabQuery.DEFAULT_PAGE : request.limit();
        if (limit < 1 || limit > BaobabQuery.MAX_PAGE) throw new BaobabValidationException("limit is 1 to " + BaobabQuery.MAX_PAGE + ".");
        String filters = request.filters() == null || request.filters().isNull() ? null : objectMapper.writeValueAsString(request.filters());
        BaobabQuery.Spec spec = new BaobabQuery.Spec(documentType, request.columns(), listFilters.parse(documentType, filters),
                request.groupBy(), request.orderBy(), limit, request.offset() == null ? 0 : request.offset());
        // Queries share the reports' limit: a few at once per server and per person.
        return reports.admitted(() -> {
            BaobabQuery query = queries.query(spec);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("rows", query.rows());
            if (Boolean.TRUE.equals(request.total())) answer.put("total", query.total());
            if (Boolean.TRUE.equals(request.totals())) answer.put("totals", query.totals());
            return answer;
        });
    }
}
