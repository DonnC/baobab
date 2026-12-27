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
    record Export(String documentType, String title, Format format, String filters, ReportExports.Rows rows) {
    }

    private final BResourceRegistry registry;
    private final BaobabQueries queries;
    private final BaobabListFilters listFilters;
    private final BaobabRecordAccess access;
    private final JobManager jobs;

    public ListExports(BResourceRegistry registry, BaobabQueries queries, BaobabListFilters listFilters, BaobabRecordAccess access,
            @Lazy JobManager jobs) {
        this.registry = registry;
        this.queries = queries;
        this.listFilters = listFilters;
        this.access = access;
        this.jobs = jobs;
    }

    /** Checks the export can run, then starts it; returns the background job's name. */
    public String start(String documentType, List<Column> columns, String filters, String orderBy, boolean descending, Format format) {
        BResourceDefinition definition = definition(documentType);
        // Planned now, so a column or filter the person may not read is refused here rather than in the job.
        query(definition, columns, filters, orderBy, descending).sql();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("document_type", documentType);
        args.put("columns", columns.stream().map(column -> Map.of("key", column.key(), "label", heading(column))).toList());
        args.put("filters", filters == null || filters.isBlank() ? "[]" : filters);
        if (orderBy != null && !orderBy.isBlank()) args.put("order_by", orderBy);
        args.put("descending", descending);
        args.put("format", format.name());
        return jobs.enqueue(ReportExports.BEAN, "exportList", args,
                new JobOptions(definition.resourceLabel() + " list (" + format.name() + ")", JobWorkload.LONG, null, null, null, null));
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
        return new Export(definition.resourceName(), definition.resourceLabel(), Format.valueOf(String.valueOf(args.get("format"))), filters, rows);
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
            String title = linkTitle(definition, column.key());
            if (title != null) query.formula(column.key(), "coalesce(" + column.key() + "." + title + ", " + column.key() + ")");
            else query.select(column.key());
        }
        listFilters.parse(definition.resourceName(), filters == null || filters.isBlank() ? "[]" : filters).forEach(query::where);
        if (orderBy != null && !orderBy.isBlank()) {
            if (columns.stream().noneMatch(column -> column.key().equals(orderBy))) query.select(orderBy);
            query.orderBy(orderBy, descending);
        }
        return query;
    }

    /** The field naming a Link column's records, when the person may read it; otherwise the column keeps the id. */
    private String linkTitle(BResourceDefinition definition, String key) {
        BFieldDefinition field = definition.fields().stream().filter(candidate -> key.equals(candidate.fieldname())).findFirst().orElse(null);
        if (field == null || field.fieldtype() != BFieldType.LINK || field.options() == null || field.options().isBlank()) return null;
        BResourceDefinition target = registry.find(field.options().trim()).orElse(null);
        if (target == null) return null;
        for (String title : RecordTitle.titleFields(target)) {
            try {
                queries.query(new BaobabQuery.Spec(definition.resourceName(), List.of(new BaobabQuery.Column("t", key + "." + title, null)),
                        List.of(), List.of(), List.of(), 1, 0)).sql();
                return title;
            } catch (RuntimeException unreadable) {
                // Not readable for this person: try the next title field, or keep the id.
            }
        }
        return null;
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
