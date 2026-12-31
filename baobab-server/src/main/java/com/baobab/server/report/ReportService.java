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
    private static final Pattern DAY = Pattern.compile("@(?:today|T)([+-]\\d{1,4})?");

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
    private ReportSqlDatabase sqlDatabase;
    private LinkTitles titles;
    private com.baobab.core.job.JobQueues queues;
    private ReportSchedules schedules;
    private com.baobab.core.metadata.BResourceRegistry registry;
    /** Report pages loading at once on this server; more wait briefly, then are told to try again. */
    private volatile java.util.concurrent.Semaphore running = new java.util.concurrent.Semaphore(6, true);

    @org.springframework.beans.factory.annotation.Autowired
    void concurrentPages(@org.springframework.beans.factory.annotation.Value("${baobab.reports.concurrent-pages:6}") int pages) {
        running = new java.util.concurrent.Semaphore(Math.max(1, pages), true);
    }
    /** Report pages one person may have loading at once, across every server. */
    static final int PAGES_PER_PERSON = 2;
    /** Longest a page holds its place if its server stops before giving it back. */
    static final java.time.Duration PAGE_LEASE = java.time.Duration.ofMinutes(2);
    private com.baobab.core.lock.BaobabLocks locks;

    @org.springframework.beans.factory.annotation.Autowired
    void locks(com.baobab.core.lock.BaobabLocks locks) {
        this.locks = locks;
    }
    /** A report page taking this long is logged, with the report and how long it took. */
    static final long SLOW_PAGE_MILLIS = 5_000;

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

    @org.springframework.beans.factory.annotation.Autowired
    void use(ReportSqlDatabase sqlDatabase, LinkTitles titles, com.baobab.core.metadata.BResourceRegistry registry,
            com.baobab.core.job.JobQueues queues, @Lazy ReportSchedules schedules) {
        this.queues = queues;
        this.schedules = schedules;
        this.sqlDatabase = sqlDatabase;
        this.titles = titles;
        this.registry = registry;
    }

    /** One field a report may show, filter or group by, for the report builder. */
    public record Field(String fieldname, String label, String fieldtype, String options) {
    }

    /**
     * The fields of a document type the current user may report on: their names, labels, types and, for Links, the
     * linked type, so the builder can offer that record's fields too. Passwords, tables and fields hidden from them are
     * left out; the record's name and dates are included.
     */
    public List<Field> fields(String documentType) {
        var definition = registry.find(documentType).orElseThrow(() -> new BaobabPermissionDeniedException("Not permitted to read " + documentType + "."));
        Set<String> hidden = readable.of(documentType).hiddenFields(); // refuses a type they read no records of
        List<Field> fields = new ArrayList<>();
        fields.add(new Field(BaobabConstants.FIELD_NAME, "ID", "Data", null));
        definition.fields().stream()
                .filter(field -> field.fieldtype() != com.baobab.core.metadata.BFieldType.SECRET
                        && field.fieldtype() != com.baobab.core.metadata.BFieldType.TABLE && !hidden.contains(field.fieldname()))
                .limit(500)
                .forEach(field -> fields.add(new Field(field.fieldname(), field.label() == null ? ReportPage.heading(field.fieldname(), null) : field.label(),
                        typeName(field.fieldtype()), field.fieldtype() == com.baobab.core.metadata.BFieldType.LINK
                                || field.fieldtype() == com.baobab.core.metadata.BFieldType.SELECT ? field.options() : null)));
        fields.add(new Field(BaobabConstants.FIELD_CREATED_AT, "Created", "Datetime", null));
        fields.add(new Field(BaobabConstants.FIELD_MODIFIED_AT, "Updated", "Datetime", null));
        return fields;
    }

    private static String typeName(com.baobab.core.metadata.BFieldType type) {
        return switch (type) {
            case LINK -> "Link";
            case INT -> "Int";
            case FLOAT -> "Float";
            case CURRENCY -> "Currency";
            case DATE -> "Date";
            case DATETIME -> "Datetime";
            case CHECK, BOOLEAN -> "Check";
            case SELECT -> "Select";
            default -> "Data";
        };
    }

    /**
     * A Query report not saved yet, as the builder shows it: its first rows, read exactly as the saved report would be
     * (the viewer's permissions, Link titles, headings). The Columns JSON is the report's own.
     */
    public ReportPage preview(String documentType, String queryJson, int limit) {
        ReportDefinition.QueryPart part;
        try {
            part = json.readValue(queryJson == null || queryJson.isBlank() ? "{}" : queryJson, ReportDefinition.QueryPart.class);
        } catch (RuntimeException wrong) {
            throw new BaobabValidationException("Columns, groups and order: " + wrong.getMessage());
        }
        ReportDefinition draft = new ReportDefinition("", "", ReportDefinition.QUERY, documentType, "", part, "", List.of(), true, "");
        return admitted(() -> queryPage(draft, Map.of(), 0, Math.max(1, Math.min(limit, 100)), false));
    }

    /** A report as its screen needs it before running. */
    public record Summary(String name, String title, String description, String source, List<ReportFilter> filters) {
    }

    public Summary summary(String report) {
        ReportDefinition definition = load(report);
        return new Summary(definition.name(), definition.title(), definition.description(), definition.source(), filters(report));
    }

    @Override
    public List<ReportFilter> filters(String report) {
        ReportDefinition definition = load(report);
        return filtersOf(definition).stream().map(filter -> filter.defaultValue(resolveDefault(filter.defaultValue()))).toList();
    }

    @Override
    public ReportPage page(String report, Map<String, Object> values, int offset, int limit, boolean counted) {
        if (limit < 1 || limit > BaobabQuery.MAX_PAGE) throw new BaobabValidationException("A page has 1 to " + BaobabQuery.MAX_PAGE + " rows.");
        ReportDefinition definition = load(report);
        Map<String, Object> checked = checked(definition, values);
        int from = Math.max(0, offset);
        long started = System.nanoTime();
        ReportPage page = admitted(() -> switch (definition.source()) {
            case ReportDefinition.SQL -> sqlPage(definition, checked, from, limit, counted);
            case ReportDefinition.APP -> {
                ReportPage app = source(definition).page(checked, from, limit);
                yield app.labels() == null ? app.withLabels(headings(app.columns())) : app;
            }
            default -> queryPage(definition, checked, from, limit, counted);
        });
        long millis = (System.nanoTime() - started) / 1_000_000L;
        viewed(definition, checked, from, page, millis);
        if (millis >= SLOW_PAGE_MILLIS) {
            org.slf4j.LoggerFactory.getLogger(ReportService.class).warn("Slow report page: report {} ({}), rows from {}, {} ms",
                    definition.name(), definition.source(), from, millis);
        }
        return page;
    }

    private ReportPage queryPage(ReportDefinition definition, Map<String, Object> checked, int offset, int limit, boolean counted) {
        // One row more than shown says whether another page follows, without counting.
        BaobabQuery query = query(definition, checked).offset(offset).limit(Math.min(BaobabQuery.MAX_PAGE, limit + 1));
        BaobabQuery.Spec spec = query.spec();
        List<Map<String, Object>> rows = query.rows();
        boolean more = rows.size() > limit;
        if (more) rows = rows.subList(0, limit);
        boolean totalled = spec.columns().stream().anyMatch(column -> column.aggregate() != null) && !spec.groupBy().isEmpty();
        Long total = counted ? (Long) query.total() : null;
        Map<String, Object> totals = counted && totalled ? query.totals() : null;
        if (totals != null) {
            totals = new LinkedHashMap<>(totals);
            totals.keySet().removeIf(key -> key.startsWith(SORT_PREFIX));
        }
        rows = titledGroups(definition, spec, rows);
        return new ReportPage(names(spec), rows, total, totals, more, labels(definition, spec));
    }

    /** A summary's Link columns, grouped by id, shown by title. Rows are copied, since query rows may be read-only. */
    private List<Map<String, Object>> titledGroups(ReportDefinition definition, BaobabQuery.Spec spec, List<Map<String, Object>> rows) {
        if (titles == null || registry == null || spec.columns().stream().noneMatch(column -> column.aggregate() != null)) return rows;
        var root = registry.find(definition.documentType()).orElse(null);
        if (root == null) return rows;
        List<Map<String, Object>> copied = new ArrayList<>(rows.size());
        rows.forEach(row -> {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            copy.keySet().removeIf(key -> key.startsWith(SORT_PREFIX));
            copied.add(copy);
        });
        titles.fill(root, spec.columns().stream().map(column -> column.aggregate() == null ? column.expression() : null).toList(), names(spec), copied);
        return copied;
    }

    /**
     * Runs a heavy read (a report page, a query, a preview) if this server and this person have room, so a few run at
     * once and they can't take every database connection ordinary pages need.
     */
    public <T> T admitted(java.util.function.Supplier<T> work) {
        boolean person = TenantContext.current().map(execution -> execution.userId() != null && !execution.userId().isBlank()).orElse(false);
        com.baobab.core.lock.BaobabLocks places = person ? locks.perUser() : locks.siteWide();
        com.baobab.core.lock.BaobabPermit mine = places.tryPermit("baobab.report-pages", PAGES_PER_PERSON, PAGE_LEASE)
                .orElseThrow(() -> new com.baobab.core.exception.BaobabConflictException("Your other reports are still loading. Try again when they finish."));
        boolean entered = false;
        try {
            entered = running.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS);
            if (!entered) throw new com.baobab.core.exception.BaobabConflictException("Many reports are running. Try again in a moment.");
            return work.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new com.baobab.core.exception.BaobabConflictException("The report was stopped.");
        } finally {
            if (entered) running.release();
            mine.close();
        }
    }

    /** A report opened is recorded with its filters, rows and time, as exports are, for anyone auditing who saw what. */
    private void viewed(ReportDefinition definition, Map<String, Object> filters, int offset, ReportPage page, long millis) {
        try {
            com.baobab.core.Baobab.activity().event("report.viewed").about(document(definition.name()))
                    .detail("filters", filters).detail("offset", offset).detail("shown", page.rows().size())
                    .detail("rows", page.total() != null ? page.total() : page.rows().size())
                    .detail("milliseconds", millis).record();
        } catch (RuntimeException unrecorded) {
            org.slf4j.LoggerFactory.getLogger(ReportService.class).debug("Report view not recorded: {}", unrecorded.getMessage());
        }
    }

    /** Headings people read: a field's label for a plain field or link path, otherwise the column's name as words. */
    private Map<String, String> labels(ReportDefinition definition, BaobabQuery.Spec spec) {
        Map<String, String> labels = new LinkedHashMap<>();
        var root = registry == null ? null : registry.find(definition.documentType()).orElse(null);
        List<String> names = names(spec);
        for (int i = 0; i < spec.columns().size() && i < names.size(); i++) {
            BaobabQuery.Column column = spec.columns().get(i);
            String name = names.get(i);
            boolean named = column.as() != null && !column.as().isBlank() && !column.as().equals(column.expression());
            var field = root == null || column.aggregate() != null || titles == null ? null : titles.resolve(root, plain(column.expression()));
            labels.put(name, !named && field != null && field.label() != null ? field.label() : ReportPage.heading(name, null));
        }
        return labels;
    }

    private static String plain(String expression) {
        if (expression == null) return null;
        java.util.regex.Matcher titled = java.util.regex.Pattern.compile("coalesce\\(([a-z0-9_.]+)\\.[a-z0-9_]+, \\1\\)").matcher(expression);
        return titled.matches() ? titled.group(1) : expression;
    }

    private static Map<String, String> headings(List<String> columns) {
        Map<String, String> labels = new LinkedHashMap<>();
        columns.forEach(column -> labels.put(column, ReportPage.heading(column, null)));
        return labels;
    }

    /** The headings and totals an export writes, worked out once. */
    Map<String, String> exportLabels(ReportDefinition definition, Map<String, Object> values, List<String> columns) {
        if (ReportDefinition.QUERY.equals(definition.source()) || definition.source().isEmpty()) {
            return labels(definition, query(definition, values).spec());
        }
        return headings(columns);
    }

    /** Totals over every row for an export's last line, for a Query report with groups and totals; otherwise null. */
    /**
     * How many rows an export of a document report will write, counted first so its progress shows a percent; -1 for
     * SQL and app reports, where counting could cost as much as the export.
     */
    long exportCount(ReportDefinition definition, Map<String, Object> values) {
        if (!(ReportDefinition.QUERY.equals(definition.source()) || definition.source().isEmpty())) return -1;
        try {
            return query(definition, values).total();
        } catch (RuntimeException uncounted) {
            return -1;   // the export still runs; its progress shows rows only
        }
    }

    Map<String, Object> exportTotals(ReportDefinition definition, Map<String, Object> values) {
        if (!(ReportDefinition.QUERY.equals(definition.source()) || definition.source().isEmpty())) return null;
        BaobabQuery query = query(definition, values);
        BaobabQuery.Spec spec = query.spec();
        boolean totalled = spec.columns().stream().anyMatch(column -> column.aggregate() != null) && !spec.groupBy().isEmpty();
        return totalled ? query.totals() : null;
    }

    @Override
    public String export(String report, Map<String, Object> values, Format format) {
        ReportDefinition definition = load(report);
        requireExport(definition);
        Map<String, Object> checked = checked(definition, values);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("report", definition.name());
        // Every filter goes to the job, cleared ones as "", so the job doesn't put a cleared default back.
        Map<String, Object> asRun = new LinkedHashMap<>();
        filtersOf(definition).forEach(filter -> asRun.put(filter.fieldname(), checked.getOrDefault(filter.fieldname(), "")));
        args.put("filters", asRun);
        args.put("format", format.name());
        String label = "Report " + (definition.title().isEmpty() ? definition.name() : definition.title()) + " (" + format.name() + ")";
        return once(definition.name() + "|" + format + "|" + checked, () -> jobs.enqueue(ReportExports.BEAN, "export", args,
                new JobOptions(label, JobWorkload.LONG, queues.reports(), null, BaobabConstants.Resources.REPORT, definition.name())));
    }

    @Override
    public String runSchedule(String schedule) {
        return schedules.runNow(schedule);
    }

    @Override
    public com.baobab.core.report.ScheduleDelivery delivery(String schedule, int runs) {
        return schedules.delivery(schedule, runs);
    }

    /** The current user may export {@code definition}: the Export right on its document, or on Report for SQL and app reports. */
    void requireExport(ReportDefinition definition) {
        boolean query = ReportDefinition.QUERY.equals(definition.source()) || definition.source().isEmpty();
        String exportedType = query ? definition.documentType() : BaobabConstants.Resources.REPORT;
        if (!security.hasDocumentPermission(exportedType, com.baobab.core.security.BaobabRecordAccess.EXPORT)) {
            throw new BaobabPermissionDeniedException(query
                    ? "Exporting this report needs the Export right on " + exportedType + ". Ask an administrator to add it to one of your roles."
                    : "Exporting an SQL or app report needs the Export right on Report. Ask an administrator to add it to one of your roles.");
        }
    }

    /** Recent exports by person and request, so a second click starts nothing new. */
    private final Map<String, Object[]> recentExports = java.util.Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> eldest) { return size() > 5_000; }
    });

    /** The same person asking for the same export within a minute gets the job already started, not a second one. */
    String once(String request, java.util.function.Supplier<String> start) {
        String person = TenantContext.current().map(execution -> execution.tenantId() + "/" + execution.userId()).orElse("system");
        String key = person + "|" + request;
        long now = System.currentTimeMillis();
        Object[] seen = recentExports.get(key);
        if (seen != null && now - (Long) seen[1] < 60_000L) return (String) seen[0];
        String job = start.get();
        recentExports.put(key, new Object[]{job, now});
        return job;
    }

    @Override
    public Map<String, String> sources() {
        return sources.orderedStream()
                .filter(source -> !com.baobab.core.module.AppsTurnedOff.code(org.springframework.aop.support.AopUtils.getTargetClass(source)))
                .collect(Collectors.toMap(BaobabReportSource::key, BaobabReportSource::title,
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
            // A filter left out takes its default; one sent empty means "any", so a person can clear a default.
            boolean sent = values != null && values.containsKey(filter.fieldname());
            Object value = sent ? values.get(filter.fieldname()) : resolveDefault(filter.defaultValue());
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
                sqlDatabase.query(bound.sql(), bound.parameters(), 0, 0, EXPORT_TIMEOUT_SECONDS, 500, rs -> {
                    if (columns.isEmpty()) {
                        columns.addAll(columns(rs.getMetaData()));
                        header.accept(columns);
                    }
                    count[0]++;
                    row.accept(sqlRow(rs, columns));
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
                    count[0]++;
                    row.accept(next);
                });
                return count[0];
            }
            default -> {
                BaobabQuery query = query(definition, values);
                BaobabQuery.Spec spec = query.spec();
                header.accept(names(spec));
                if (spec.columns().stream().noneMatch(column -> column.aggregate() != null)) return query.stream(row);
                // A summary: titles for its Link columns, read 500 rows at a time.
                List<Map<String, Object>> batch = new ArrayList<>();
                long streamed = query.stream(next -> {
                    batch.add(next);
                    if (batch.size() >= 500) {
                        titledGroups(definition, spec, batch).forEach(row);
                        batch.clear();
                    }
                });
                titledGroups(definition, spec, batch).forEach(row);
                return streamed;
            }
        }
    }

    private BaobabQuery query(ReportDefinition definition, Map<String, Object> values) {
        if (definition.documentType().isEmpty()) throw new BaobabValidationException("Choose the report's Document.");
        ReportDefinition.QueryPart part = definition.query();
        List<FilterCriterion> where = new ArrayList<>(definition.fixed(listFilters::parse));
        List<BaobabQuery.Column> columns = new ArrayList<>(titled(definition, part.columns()));
        List<BaobabQuery.Order> order = sortedByTitle(definition, columns, part.orderBy());
        BaobabQuery query = queries.query(new BaobabQuery.Spec(definition.documentType(), columns, where,
                part.groupBy(), order, BaobabQuery.DEFAULT_PAGE, 0));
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

    /** Hidden columns a summary sorts its Link columns by; never shown, exported or totalled. */
    static final String SORT_PREFIX = "__sort_";
    /** The query planner's column limit. */
    private static final int MAX_QUERY_COLUMNS = 50;

    /**
     * A summary groups a Link column by id and shows the title afterwards, so sorting by that column would follow ids.
     * Such a sort uses a hidden column holding the title instead ({@code max(project.project_name)}), keeping the
     * grouping by id. Adds those columns to {@code columns}; other sorts are kept.
     */
    private List<BaobabQuery.Order> sortedByTitle(ReportDefinition definition, List<BaobabQuery.Column> columns, List<BaobabQuery.Order> order) {
        if (order == null || order.isEmpty() || titles == null || registry == null
                || columns.stream().noneMatch(column -> column.aggregate() != null)) return order;
        var root = registry.find(definition.documentType()).orElse(null);
        if (root == null) return order;
        List<BaobabQuery.Order> out = new ArrayList<>(order.size());
        for (BaobabQuery.Order sort : order) {
            BaobabQuery.Column sorted = columns.stream().filter(column -> column.aggregate() == null && (sort.column().equals(column.as())
                    || (column.as() == null || column.as().isBlank()) && sort.column().equals(column.expression()))).findFirst().orElse(null);
            // Only a title the person may read, and only while the query has room for one more column; otherwise
            // the sort follows the ids, as before.
            String title = sorted == null || columns.size() >= MAX_QUERY_COLUMNS ? null : titles.readableTitle(root, sorted.expression().trim());
            if (title == null) {
                out.add(sort);
                continue;
            }
            String hidden = SORT_PREFIX + out.size();
            columns.add(new BaobabQuery.Column(hidden, title, BaobabQuery.Aggregate.MAX));
            out.add(new BaobabQuery.Order(hidden, sort.descending()));
        }
        return out;
    }

    /** Plain Link columns show the linked record's title rather than its id, named as before. */
    private List<BaobabQuery.Column> titled(ReportDefinition definition, List<BaobabQuery.Column> columns) {
        var root = registry == null ? null : registry.find(definition.documentType()).orElse(null);
        if (root == null || titles == null) return columns;
        // A summary groups by the Link's id: titles can repeat (two projects called "Support"), and grouping by them
        // would add those records together.
        if (columns.stream().anyMatch(column -> column.aggregate() != null)) return columns;
        List<BaobabQuery.Column> out = new ArrayList<>(columns.size());
        for (BaobabQuery.Column column : columns) {
            String titledExpression = column.aggregate() == null ? titles.expression(root, column.expression()) : null;
            if (titledExpression == null) {
                out.add(column);
            } else {
                String name = column.as() == null || column.as().isBlank() ? column.expression() : column.as();
                out.add(new BaobabQuery.Column(name, titledExpression, null));
            }
        }
        return out;
    }

    private ReportPage sqlPage(ReportDefinition definition, Map<String, Object> values, int offset, int limit, boolean counted) {
        ReportSql.Bound bound = bind(definition, values);
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        sqlDatabase.query(bound.sql(), bound.parameters(), offset, limit + 1, PAGE_TIMEOUT_SECONDS, 0, rs -> {
            if (columns.isEmpty()) columns.addAll(columns(rs.getMetaData()));
            rows.add(sqlRow(rs, columns));
        });
        boolean more = rows.size() > limit;
        List<Map<String, Object>> shown = more ? rows.subList(0, limit) : rows;
        Long total = counted ? (Long) sqlDatabase.count(bound.sql(), bound.parameters(), PAGE_TIMEOUT_SECONDS) : null;
        return new ReportPage(columns, shown, total, null, more, headings(columns));
    }

    /** Has the database check a Query report as it is saved, with its columns as they will run. */
    void checkQuery(ReportDefinition definition) {
        if (definition.query() == null || definition.query().columns() == null || definition.query().columns().isEmpty()) {
            throw new BaobabValidationException("Columns: choose at least one column, such as {\"columns\": [{\"expression\": \"name\"}]}.");
        }
        query(definition, Map.of()).check();
    }

    /** Has the database check an SQL report as it is saved, through the same login and isolation it runs with. */
    void checkSql(ReportDefinition definition) {
        ReportSql.Bound bound = bind(definition, Map.of());
        sqlDatabase.explain(bound.sql(), bound.parameters(), PAGE_TIMEOUT_SECONDS);
    }

    private ReportSql.Bound bind(ReportDefinition definition, Map<String, Object> values) {
        if (definition.sql().isEmpty()) throw new BaobabValidationException("Write the report's SQL.");
        Map<String, String> types = new LinkedHashMap<>();
        definition.filters().forEach(filter -> types.put(filter.fieldname(), filter.fieldtype()));
        return ReportSql.bind(definition.sql(), values, types, sqlDatabase::table);
    }

    private static List<String> columns(ResultSetMetaData metadata) throws java.sql.SQLException {
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
            String label = metadata.getColumnLabel(i);
            if ("tenant_id".equalsIgnoreCase(label)) continue;
            String name = label.toLowerCase(java.util.Locale.ROOT);
            if (columns.contains(name)) {
                throw new BaobabValidationException("Two columns are called \"" + name + "\". Name each one differently with AS.");
            }
            columns.add(name);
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
        BaobabReportSource found = sources.orderedStream().filter(source -> source.key().equals(definition.appReport())).findFirst()
                .orElseThrow(() -> new BaobabValidationException("No app report \"" + definition.appReport() + "\" on this server."));
        com.baobab.core.module.AppsTurnedOff.appOfCode(org.springframework.aop.support.AopUtils.getTargetClass(found).getName())
                .ifPresent(app -> { throw new com.baobab.core.exception.BaobabPermissionDeniedException(com.baobab.core.module.AppsTurnedOff.refusal(app)); });
        return found;
    }

    static List<String> names(BaobabQuery.Spec spec) {
        if (spec.columns().isEmpty()) return List.of("name");
        return spec.columns().stream().map(column -> column.as() == null || column.as().isBlank() ? column.expression() : column.as())
                .filter(name -> !name.startsWith(SORT_PREFIX)).toList();
    }

    private static Object resolveDefault(Object value) {
        if (value instanceof String text) {
            Matcher day = DAY.matcher(text.trim());
            if (day.matches()) {
                return com.baobab.core.Baobab.settings().today().plusDays(day.group(1) == null ? 0 : Integer.parseInt(day.group(1))).toString();
            }
            if ("@me".equals(text.trim())) return TenantContext.current().map(execution -> execution.userId()).orElse(null);
        }
        return value;
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof String text && text.isBlank();
    }
}
