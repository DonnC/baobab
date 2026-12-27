package com.baobab.server.report;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobWorkload;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReportSource;
import com.baobab.core.report.BaobabReporting;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.BaobabListFilters;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSetMetaData;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Runs Report records for the current user: their filters, a page of rows, or an export as a background job. Query
 * reports run through {@link BaobabQueries} with the person's access; SQL reports read the whole workspace and need
 * Report's Run SQL reports right; App reports run the app's {@link BaobabReportSource} as the person.
 */
@Service
public class ReportService implements BaobabReporting {
    static final String WRITE_SQL = "write_sql_reports";
    static final String RUN_SQL = "run_sql_reports";
    static final int PAGE_TIMEOUT_SECONDS = 30;
    static final int EXPORT_TIMEOUT_SECONDS = 600;
    static final int MAX_EXPORT_ROWS = 1_000_000;
    private static final Pattern DAY = Pattern.compile("@today([+-]\\d{1,4})?");

    private final DocumentService<BaobabDocument> documents;
    private final BaobabReadableRecords readable;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;
    private final BaobabQueries queries;
    private final BaobabListFilters listFilters;
    private final BaobabDB db;
    private final JobManager jobs;
    private final ObjectProvider<BaobabReportSource> sources;
    private final ObjectMapper json;

    public ReportService(@Lazy DocumentService<BaobabDocument> documents, BaobabReadableRecords readable, BaobabRecordAccess access,
            @Lazy BaobabSecurityService security, BaobabQueries queries, BaobabListFilters listFilters, BaobabDB db,
            @Lazy JobManager jobs, ObjectProvider<BaobabReportSource> sources, ObjectMapper json) {
        this.documents = documents;
        this.readable = readable;
        this.access = access;
        this.security = security;
        this.queries = queries;
        this.listFilters = listFilters;
        this.db = db;
        this.jobs = jobs;
        this.sources = sources;
        this.json = json;
    }

    @Override
    public List<ReportFilter> filters(String report) {
        ReportDefinition definition = load(report);
        return filtersOf(definition).stream().map(filter -> filter.defaultValue(resolveDefault(filter.defaultValue()))).toList();
    }

    @Override
    public ReportPage page(String report, Map<String, Object> values, int offset, int limit) {
        if (limit < 1 || limit > BaobabQuery.MAX_PAGE) throw new BaobabValidationException("A page has 1 to " + BaobabQuery.MAX_PAGE + " rows.");
        ReportDefinition definition = load(report);
        Map<String, Object> checked = checked(definition, values);
        return switch (definition.source()) {
            case ReportDefinition.SQL -> sqlPage(definition, checked, Math.max(0, offset), limit);
            case ReportDefinition.APP -> source(definition).page(checked, Math.max(0, offset), limit);
            default -> {
                BaobabQuery query = query(definition, checked).offset(Math.max(0, offset)).limit(limit);
                BaobabQuery.Spec spec = query.spec();
                boolean totalled = spec.columns().stream().anyMatch(column -> column.aggregate() != null);
                yield new ReportPage(names(spec), query.rows(), query.total(),
                        totalled && !spec.groupBy().isEmpty() ? query.totals() : null);
            }
        };
    }

    @Override
    public String export(String report, Map<String, Object> values, Format format) {
        ReportDefinition definition = load(report);
        Map<String, Object> checked = checked(definition, values);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("report", definition.name());
        args.put("filters", checked);
        args.put("format", format.name());
        String label = "Report " + (definition.title().isEmpty() ? definition.name() : definition.title()) + " (" + format.name() + ")";
        return jobs.enqueue(ReportExports.BEAN, "export", args,
                new JobOptions(label, JobWorkload.LONG, null, null, BaobabConstants.Resources.REPORT, definition.name()));
    }

    @Override
    public Map<String, String> sources() {
        return sources.orderedStream().collect(Collectors.toMap(BaobabReportSource::key, BaobabReportSource::title,
                (first, second) -> first, TreeMap::new));
    }

    /** The report as the current user may run it: one they may read, enabled, and for SQL one they may run. */
    ReportDefinition load(String report) {
        String type = BaobabConstants.Resources.REPORT;
        if (report == null || report.isBlank() || !access.canReach(type, BaobabRecordAccess.READ)
                || readable.of(type).idsWhere(List.of(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.EQ, report)), 1).isEmpty()) {
            throw new BaobabNotFoundException(type, String.valueOf(report));
        }
        BaobabDocument found = documents.getDocument(type, report).orElseThrow(() -> new BaobabNotFoundException(type, report));
        ReportDefinition definition = ReportDefinition.of(found, json);
        if (!definition.enabled()) throw new BaobabValidationException("This report is turned off.");
        if (ReportDefinition.SQL.equals(definition.source()) && !security.hasDocumentPermission(type, RUN_SQL)) {
            throw new BaobabPermissionDeniedException("SQL reports read the whole workspace, so they need Report's Run SQL reports right.");
        }
        return definition;
    }

    BaobabDocument document(String report) {
        return documents.getDocument(BaobabConstants.Resources.REPORT, report).orElseThrow();
    }

    List<ReportFilter> filtersOf(ReportDefinition definition) {
        return ReportDefinition.APP.equals(definition.source()) ? source(definition).filters() : definition.filters();
    }

    /** The values of the report's own filters only, with defaults filled in; a required one left empty is refused. */
    Map<String, Object> checked(ReportDefinition definition, Map<String, Object> values) {
        Map<String, Object> checked = new LinkedHashMap<>();
        for (ReportFilter filter : filtersOf(definition)) {
            Object value = values == null ? null : values.get(filter.fieldname());
            if (empty(value)) value = resolveDefault(filter.defaultValue());
            if (empty(value)) {
                if (filter.required()) throw new BaobabValidationException((filter.label() == null ? filter.fieldname() : filter.label()) + " is required.");
                continue;
            }
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw new BaobabValidationException(filter.fieldname() + " must be one value.");
            }
            checked.put(filter.fieldname(), value);
        }
        return checked;
    }

    /** Every row of the report for an export, a piece at a time: the column names first, then each row. */
    long stream(ReportDefinition definition, Map<String, Object> values, Consumer<List<String>> header, Consumer<Map<String, Object>> row) {
        switch (definition.source()) {
            case ReportDefinition.SQL -> {
                ReportSql.Bound bound = bind(definition, values);
                long[] count = {0};
                List<String> columns = new ArrayList<>();
                db.tenantQuery(bound.sql(), bound.parameters(), 0, MAX_EXPORT_ROWS, EXPORT_TIMEOUT_SECONDS, 500, rs -> {
                    if (columns.isEmpty()) {
                        columns.addAll(columns(rs.getMetaData()));
                        header.accept(columns);
                    }
                    row.accept(sqlRow(rs, columns));
                    count[0]++;
                });
                return count[0];
            }
            case ReportDefinition.APP -> {
                boolean[] started = {false};
                long[] count = {0};
                source(definition).stream(values, next -> {
                    if (!started[0]) {
                        header.accept(List.copyOf(next.keySet()));
                        started[0] = true;
                    }
                    if (++count[0] > MAX_EXPORT_ROWS) throw new BaobabValidationException("An export has at most " + MAX_EXPORT_ROWS + " rows.");
                    row.accept(next);
                });
                return count[0];
            }
            default -> {
                BaobabQuery query = query(definition, values);
                header.accept(names(query.spec()));
                return query.stream(row);
            }
        }
    }

    private BaobabQuery query(ReportDefinition definition, Map<String, Object> values) {
        if (definition.documentType().isEmpty()) throw new BaobabValidationException("Choose the report's Document.");
        ReportDefinition.QueryPart part = definition.query();
        List<FilterCriterion> where = new ArrayList<>(definition.fixed(listFilters::parse));
        BaobabQuery query = queries.query(new BaobabQuery.Spec(definition.documentType(), part.columns(), where, part.groupBy(),
                part.orderBy(), BaobabQuery.DEFAULT_PAGE, 0));
        for (ReportFilter filter : definition.filters()) {
            Object value = values.get(filter.fieldname());
            if (empty(value)) continue;
            String target = filter.field() == null || filter.field().isBlank() ? filter.fieldname() : filter.field();
            String operator = filter.operator() == null || filter.operator().isBlank() ? "=" : filter.operator();
            if (target.contains(".")) {
                query.where(target, operator, value);
            } else {
                // Converted, checked and @me / @today resolved as list filters are, so a value suits its field.
                listFilters.parse(definition.documentType(), json.writeValueAsString(List.of(List.of(target, operator, value))))
                        .forEach(query::where);
            }
        }
        return query;
    }

    private ReportPage sqlPage(ReportDefinition definition, Map<String, Object> values, int offset, int limit) {
        ReportSql.Bound bound = bind(definition, values);
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        db.tenantQuery(bound.sql(), bound.parameters(), offset, limit, PAGE_TIMEOUT_SECONDS, 0, rs -> {
            if (columns.isEmpty()) columns.addAll(columns(rs.getMetaData()));
            rows.add(sqlRow(rs, columns));
        });
        return new ReportPage(columns, rows, db.tenantQueryCount(bound.sql(), bound.parameters(), PAGE_TIMEOUT_SECONDS), null);
    }

    private ReportSql.Bound bind(ReportDefinition definition, Map<String, Object> values) {
        if (definition.sql().isEmpty()) throw new BaobabValidationException("Write the report's SQL.");
        Set<String> known = definition.filters().stream().map(ReportFilter::fieldname).collect(Collectors.toSet());
        return ReportSql.bind(definition.sql(), values, known);
    }

    private static List<String> columns(ResultSetMetaData metadata) throws java.sql.SQLException {
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
            String label = metadata.getColumnLabel(i);
            if (!"tenant_id".equalsIgnoreCase(label)) columns.add(label.toLowerCase(java.util.Locale.ROOT).equals(label) ? label : label.toLowerCase(java.util.Locale.ROOT));
        }
        return columns;
    }

    private static Map<String, Object> sqlRow(java.sql.ResultSet rs, List<String> columns) throws java.sql.SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        for (String column : columns) {
            Object value = rs.getObject(column);
            if (value instanceof java.sql.Date date) value = date.toLocalDate();
            else if (value instanceof java.sql.Timestamp time) value = time.toLocalDateTime();
            else if (value != null && !(value instanceof Number || value instanceof String || value instanceof Boolean)) value = value.toString();
            row.put(column, value);
        }
        return row;
    }

    private BaobabReportSource source(ReportDefinition definition) {
        return sources.orderedStream().filter(source -> source.key().equals(definition.appReport())).findFirst()
                .orElseThrow(() -> new BaobabValidationException("No app report \"" + definition.appReport() + "\" on this server."));
    }

    static List<String> names(BaobabQuery.Spec spec) {
        if (spec.columns().isEmpty()) return List.of("name");
        return spec.columns().stream().map(column -> column.as() == null || column.as().isBlank() ? column.expression() : column.as()).toList();
    }

    private static Object resolveDefault(Object value) {
        if (value instanceof String text) {
            Matcher day = DAY.matcher(text.trim());
            if (day.matches()) {
                return LocalDate.now().plusDays(day.group(1) == null ? 0 : Integer.parseInt(day.group(1))).toString();
            }
            if ("@me".equals(text.trim())) return TenantContext.current().map(execution -> execution.userId()).orElse(null);
        }
        return value;
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof String text && text.isBlank();
    }
}
