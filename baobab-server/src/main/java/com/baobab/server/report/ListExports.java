package com.baobab.server.report;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.server.api.BaobabListFilters;
import com.baobab.server.api.RecordTitle;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exports a Desk list, with its filters, columns and order, as a background job through the same writers reports use.
 * It reads through {@link BaobabQuery}, so the file holds only the records and fields the person asking could open, and
 * a Link column holds the linked record's title instead of its id when they may read it.
 */
@Service
public class ListExports {
    /** Most columns a list export holds. */
    static final int MAX_COLUMNS = 50;

    /** A column as Desk shows it: the field and its heading. */
    public record Column(@JsonProperty("key") String key, @JsonProperty("label") String label) {
    }

    /** What the export job writes. */
    record Export(String documentType, String title, Format format, String filters, ReportExports.Rows rows, long total) {
    }

    private final BResourceRegistry registry;
    private final BaobabQueries queries;
    private final BaobabListFilters listFilters;
    private final BaobabRecordAccess access;
    private final JobManager jobs;
    private final LinkTitles titles;
    private final com.baobab.core.security.BaobabSecurityService security;
    private final com.baobab.core.job.JobQueues queues;
    @org.springframework.beans.factory.annotation.Autowired @Lazy
    private ReportService reports;

    public ListExports(BResourceRegistry registry, BaobabQueries queries, BaobabListFilters listFilters, BaobabRecordAccess access,
            @Lazy JobManager jobs, LinkTitles titles, @Lazy com.baobab.core.security.BaobabSecurityService security,
            com.baobab.core.job.JobQueues queues) {
        this.titles = titles;
        this.security = security;
        this.queues = queues;
        this.registry = registry;
        this.queries = queries;
        this.listFilters = listFilters;
        this.access = access;
        this.jobs = jobs;
    }

    /** Checks the export can run, then starts it; returns the background job's name. */
    public String start(String documentType, List<Column> columns, String filters, String orderBy, boolean descending, Format format) {
        BResourceDefinition definition = definition(documentType);
        if (!security.hasDocumentPermission(documentType, com.baobab.core.security.BaobabRecordAccess.EXPORT)) {
            throw new BaobabPermissionDeniedException("Exporting " + definition.resourceLabel()
                    + " to a file needs its Export right. Ask an administrator to add it to one of your roles.");
        }
        // Planned now, so a column or filter the person may not read is refused here rather than in the job.
        query(definition, columns, filters, orderBy, descending).sql();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("document_type", documentType);
        args.put("columns", columns.stream().map(column -> Map.of("key", column.key(), "label", heading(column))).toList());
        args.put("filters", filters == null || filters.isBlank() ? "[]" : filters);
        if (orderBy != null && !orderBy.isBlank()) args.put("order_by", orderBy);
        args.put("descending", descending);
        args.put("format", format.name());
        return reports.once("list|" + args, () -> jobs.enqueue(ReportExports.BEAN, "exportList", args,
                new JobOptions(definition.resourceLabel() + " list (" + format.name() + ")", JobWorkload.LONG, queues.reports(), null, null, null)));
    }

    @SuppressWarnings("unchecked")
    Export export(Map<String, Object> args) {
        BResourceDefinition definition = definition(String.valueOf(args.get("document_type")));
        List<Column> columns = ((List<Map<String, Object>>) args.getOrDefault("columns", List.of())).stream()
                .map(column -> new Column(String.valueOf(column.get("key")), String.valueOf(column.get("label")))).toList();
        String filters = String.valueOf(args.getOrDefault("filters", "[]"));
        Object orderBy = args.get("order_by");
        BaobabQuery query = query(definition, columns, filters, orderBy == null ? null : orderBy.toString(),
                Boolean.TRUE.equals(args.get("descending")));
        List<String> headings = headings(columns);
        ReportExports.Rows rows = (header, row) -> {
            header.accept(headings);
            query.stream(next -> {
                Map<String, Object> out = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) out.put(headings.get(i), next.get(columns.get(i).key()));
                row.accept(out);
            });
        };
        // Counted first, in the export's job, so its progress shows a percent: one count on the list's own filters.
        return new Export(definition.resourceName(), definition.resourceLabel(), Format.valueOf(String.valueOf(args.get("format"))), filters, rows,
                query.total());
    }

    private BResourceDefinition definition(String documentType) {
        BResourceDefinition definition = registry.find(documentType).orElse(null);
        if (definition == null || !access.canReach(documentType, BaobabRecordAccess.READ)) {
            throw new BaobabPermissionDeniedException("You may not read " + documentType + ".");
        }
        return definition;
    }

    private BaobabQuery query(BResourceDefinition definition, List<Column> columns, String filters, String orderBy, boolean descending) {
        if (columns == null || columns.isEmpty()) throw new BaobabValidationException("Choose at least one column to export.");
        if (columns.size() > MAX_COLUMNS) throw new BaobabValidationException("An export has at most " + MAX_COLUMNS + " columns.");
        BaobabQuery query = queries.query(new BaobabQuery.Spec(definition.resourceName(), List.of(), List.of(), List.of(), List.of(),
                BaobabQuery.DEFAULT_PAGE, 0));
        for (Column column : columns) {
            if (column.key() == null || !column.key().matches("[a-z_][a-z0-9_]{0,63}")) {
                throw new BaobabValidationException("\"" + column.key() + "\" is not a field.");
            }
            String titled = titles.expression(definition, column.key());
            if (titled != null) query.formula(column.key(), titled);
            else query.select(column.key());
        }
        listFilters.parse(definition.resourceName(), filters == null || filters.isBlank() ? "[]" : filters).forEach(query::where);
        if (orderBy != null && !orderBy.isBlank()) {
            if (columns.stream().noneMatch(column -> column.key().equals(orderBy))) query.select(orderBy);
            query.orderBy(orderBy, descending);
        }
        return query;
    }

    private static String heading(Column column) {
        return column.label() == null || column.label().isBlank() ? column.key() : column.label().trim();
    }

    private static List<String> headings(List<Column> columns) {
        List<String> headings = new ArrayList<>();
        for (Column column : columns) {
            String heading = heading(column);
            while (headings.contains(heading)) heading = heading + " (" + column.key() + ")";
            headings.add(heading);
        }
        return headings;
    }
}
