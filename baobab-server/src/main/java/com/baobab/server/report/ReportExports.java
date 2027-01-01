package com.baobab.server.report;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobResult;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.report.ReportPage;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.files.BaobabFileService;
import com.baobab.server.print.PrintService;
import java.util.function.BiConsumer;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Exports a report or a Desk list as CSV, Excel or PDF in a background job, as the person who asked: the file is stored
 * privately for them, the run is recorded in the activity log, and they are told in their Baobab inbox (and any other
 * channel set up) with a link to the file. Rows are written as they arrive, so a large export never sits in memory.
 * <ul>
 *   <li>CSV is the data itself: column headings, then every row at full precision, no total line.</li>
 *   <li>Excel adds the total line, shows decimals to two places (each cell keeps every digit) and says when text was
 *   longer than a cell holds.</li>
 *   <li>PDF prints the filters used, at most {@value #MAX_PDF_ROWS} rows and the total line, and stops reading rows
 *   once it has them.</li>
 * </ul>
 */
@Component(ReportExports.BEAN)
public class ReportExports {
    static final String BEAN = "baobabReportExports";
    /** Most rows a PDF prints; a longer report says so at its end. Use CSV or Excel for everything. */
    static final int MAX_PDF_ROWS = 5_000;
    /** The most characters an Excel cell holds; longer text is cut and says so. */
    static final int MAX_EXCEL_TEXT = 32_000;
    /** The most data rows an Excel sheet holds: the format's 1,048,576 rows, one of them the heading. */
    static final int EXCEL_SHEET_ROWS = 1_048_575;
    /** Data rows per sheet ({@code baobab.reports.excel-sheet-rows}, at most {@link #EXCEL_SHEET_ROWS}). */
    private int sheetRows = EXCEL_SHEET_ROWS;

    @Autowired
    void setSheetRows(@Value("${baobab.reports.excel-sheet-rows:1048575}") int rows) {
        this.sheetRows = Math.max(1, Math.min(EXCEL_SHEET_ROWS, rows));
    }

    private static void heading(Worksheet sheet, List<String> headings) {
        for (int c = 0; c < headings.size(); c++) sheet.value(0, c, headings.get(c));
        if (!headings.isEmpty()) {
            sheet.range(0, 0, 0, headings.size() - 1).style().bold().fillColor("F3F4F6").set();
            sheet.freezePane(0, 1);
        }
    }
    /** Folder export files are stored in; {@link ReportFileRetention} deletes them after baobab.reports.keep-files-days. */
    static final String EXPORT_FOLDER = "exports";
    private static final Logger LOG = LoggerFactory.getLogger(ReportExports.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");

    private final ReportService reports;
    private final ListExports lists;
    private final BaobabSecurityService security;
    private final BaobabFileService files;
    private final ObjectProvider<PrintService> printing;
    private final ObjectProvider<BaobabNotifications> notifications;

    public ReportExports(ReportService reports, ListExports lists, @Lazy BaobabSecurityService security, @Lazy BaobabFileService files,
            ObjectProvider<PrintService> printing, ObjectProvider<BaobabNotifications> notifications) {
        this.reports = reports;
        this.lists = lists;
        this.security = security;
        this.files = files;
        this.printing = printing;
        this.notifications = notifications;
    }

    private BaobabProgressTracker progress;

    /** Rows written so far, live in the Desk of the person who asked: {@code Baobab.progress("export:<job>")}. */
    @Autowired(required = false)
    void setProgress(BaobabProgressTracker progress) {
        this.progress = progress;
    }

    @BaobabJob(label = "Report export", description = "Exports a report as CSV, Excel or PDF for the person who asked.")
    public JobResult export(JobContext context) {
        String owner = context.submittedBy();
        return security.callAsUser(context.tenant(), owner, () -> run(context, owner));
    }

    /** Rows to write: the header first, then each row keyed by the header's names. */
    @FunctionalInterface
    interface Rows {
        void stream(Consumer<List<String>> header, Consumer<Map<String, Object>> row);
    }

    @BaobabJob(label = "List export", description = "Exports a Desk list, with its filters, columns and order, as CSV, Excel or PDF for the person who asked.")
    public JobResult exportList(JobContext context) {
        String owner = context.submittedBy();
        return security.callAsUser(context.tenant(), owner, () -> runList(context, owner));
    }

    private JobResult runList(JobContext context, String owner) {
        ListExports.Export export = lists.export(context.arguments());
        String title = export.title();
        String filters = export.filters() == null || export.filters().isEmpty() || "[]".equals(String.valueOf(export.filters()))
                ? "No filters: every row." : "Filters: " + export.filters();
        // A list's columns already carry the headings Desk showed.
        Shape shape = new Shape(title, columns -> {
            Map<String, String> same = new LinkedHashMap<>();
            columns.forEach(column -> same.put(column, column));
            return same;
        }, null, filters, export.total());
        return write(context, export.format(), export.rows(), shape, written -> {
            Baobab.activity().event("list.exported").label(title + " exported as " + label(written.format()))
                    .detail("document_type", export.documentType()).detail("format", written.format().name()).detail("rows", written.rows())
                    .detail("seconds", written.seconds()).detail("filters", export.filters()).detail("file", written.file().toString()).record();
            notifyReady(owner, null, title, written);
        });
    }

    /**
     * What an export writes besides the rows: headings for column names, the total line, the filters used, and how
     * many rows it will write when that was counted first (-1 when not, so progress shows rows without a percent).
     */
    private record Shape(String title, Function<List<String>, Map<String, String>> labels, Map<String, Object> totals, String filters,
                         long rows) {
    }

    /** What was written, for the activity record and the notification. */
    record Written(Format format, long rows, UUID file, long seconds, String note) {
    }

    @FunctionalInterface
    private interface Finished {
        void done(Written written);
    }

    @SuppressWarnings("unchecked")
    private JobResult run(JobContext context, String owner) {
        Map<String, Object> args = context.arguments();
        String report = String.valueOf(args.get("report"));
        Format format = Format.valueOf(String.valueOf(args.get("format")));
        Map<String, Object> filters = args.get("filters") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        return exportReport(context, report, format, filters, (definition, written) ->
                notifyReady(owner, definition, definition.title().isEmpty() ? "Report" : definition.title(), written));
    }

    /**
     * Writes a report's file as the current user, records it in the report's activity, then hands what was written to
     * {@code after}: the person who asked is told for an export, a schedule's recipients for a scheduled run.
     */
    JobResult exportReport(JobContext context, String report, Format format, Map<String, Object> filters,
                           BiConsumer<ReportDefinition, Written> after) {
        ReportDefinition definition = reports.load(report);
        Map<String, Object> values = reports.checked(definition, filters);
        String title = definition.title().isEmpty() ? "Report" : definition.title();
        Map<String, Object> totals = format == Format.CSV ? null : reports.exportTotals(definition, values);
        Shape shape = new Shape(title, columns -> reports.exportLabels(definition, values, columns), totals, describe(definition, values),
                reports.exportCount(definition, values));
        return write(context, format, (header, row) -> reports.stream(definition, values, header, row), shape, written -> {
            Baobab.activity().event("report.exported").about(reports.document(report))
                    .detail("format", written.format().name()).detail("rows", written.rows()).detail("seconds", written.seconds())
                    .detail("filters", values).detail("file", written.file().toString()).record();
            after.accept(definition, written);
        });
    }

    /** "Filters: Status = Open, From = 2026-11-27", or that none were used, for the top of a PDF. */
    private static String describe(ReportDefinition definition, Map<String, Object> values) {
        if (values.isEmpty()) return "No filters: every row.";
        Map<String, String> labels = new LinkedHashMap<>();
        definition.filters().forEach(filter -> labels.put(filter.fieldname(),
                filter.label() == null || filter.label().isBlank() ? ReportPage.heading(filter.fieldname(), null) : filter.label()));
        return "Filters: " + values.entrySet().stream()
                .map(entry -> labels.getOrDefault(entry.getKey(), ReportPage.heading(entry.getKey(), null)) + " = " + entry.getValue())
                .collect(Collectors.joining(", "));
    }

    private JobResult write(JobContext context, Format format, Rows source, Shape shape, Finished finished) {
        String title = shape.title();
        long started = System.nanoTime();
        Path file = null;
        var shown = progress == null ? null : progress.of("export:" + context.name()).shownTo(context.submittedBy());
        if (shown != null) shown.at(0, shape.rows(), "Exporting " + title);
        try {
            file = Files.createTempFile("baobab-report-", "." + extension(format));
            String[] note = {null};
            long rows = switch (format) {
                case CSV -> csv(source, shape, file, context, shown);
                case XLSX -> excel(source, shape, file, context, note, shown);
                case PDF -> pdf(source, shape, file, context, note);
            };
            String fileName = safe(title) + "-" + LocalDateTime.now().format(STAMP) + "." + extension(format);
            UUID id = UUID.fromString(files.storeGeneratedPrivate(fileName, contentType(format), file, EXPORT_FOLDER).fileId());
            finished.done(new Written(format, rows, id, (System.nanoTime() - started) / 1_000_000_000L, note[0]));
            if (shown != null) shown.finish(title + ": " + String.format(Locale.ROOT, "%,d", rows) + " rows exported");
            return JobResult.file(id);
        } catch (IOException failed) {
            if (shown != null) shown.fail("The export of " + title + " stopped.");
            throw new UncheckedIOException("The export could not be written: " + failed.getMessage(), failed);
        } catch (RuntimeException stopped) {
            if (shown != null) shown.fail("The export of " + title + " stopped.");
            throw stopped;
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    LOG.debug("Could not delete {}", file);
                }
            }
        }
    }

    private static List<String> headings(List<String> columns, Shape shape) {
        Map<String, String> labels = shape.labels().apply(columns);
        return columns.stream().map(column -> ReportPage.heading(column, labels)).toList();
    }

    private long csv(Rows source, Shape shape, Path file, JobContext context,
                     com.baobab.core.progress.@Nullable BaobabProgress shown) throws IOException {
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write('\uFEFF'); // so Excel reads the file as UTF-8
            List<String> columns = new ArrayList<>();
            long[] count = {0};
            source.stream(header -> {
                columns.addAll(header);
                line(out, headings(header, shape));
            }, row -> {
                List<String> cells = new ArrayList<>(columns.size());
                for (String column : columns) cells.add(cell(row.get(column)));
                line(out, cells);
                if (++count[0] % 5_000 == 0) {
                    context.checkActive();
                    if (shown != null) shown.set(count[0]);
                }
            });
            return count[0];
        }
    }

    private long excel(Rows source, Shape shape, Path file, JobContext context, String[] note,
                       com.baobab.core.progress.@Nullable BaobabProgress shown) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); Workbook workbook = new Workbook(out, "Baobab", "1.0")) {
            // A sheet holds sheetRows data rows under its heading (Excel's limit is 1,048,576 rows); the next rows go on
            // a new sheet with the same heading, so a large export is complete, not cut or refused.
            Worksheet[] sheet = {workbook.newWorksheet(sheetName(shape.title()))};
            List<String> columns = new ArrayList<>();
            List<String> headings = new ArrayList<>();
            long[] count = {0};
            long[] cut = {0};
            int[] onSheet = {0};
            int[] sheets = {1};
            source.stream(header -> {
                columns.addAll(header);
                headings.addAll(headings(header, shape));
                heading(sheet[0], headings);
            }, row -> {
                if (onSheet[0] == sheetRows) {
                    try {
                        sheet[0].finish();
                    } catch (IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                    sheets[0]++;
                    sheet[0] = workbook.newWorksheet(sheetName(shape.title(), sheets[0]));
                    heading(sheet[0], headings);
                    onSheet[0] = 0;
                }
                int r = ++onSheet[0];
                count[0]++;
                for (int c = 0; c < columns.size(); c++) {
                    if (excelCell(sheet[0], r, c, row.get(columns.get(c)))) cut[0]++;
                }
                if (r % 1_000 == 0) {
                    try {
                        sheet[0].flush();
                    } catch (IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                    context.checkActive();
                    if (shown != null) shown.set(count[0]);
                }
            });
            Worksheet tail = sheet[0];
            int last = onSheet[0] + 1;
            if (shape.totals() != null && !shape.totals().isEmpty() && !columns.isEmpty()) {
                for (int c = 0; c < columns.size(); c++) {
                    Object value = shape.totals().get(columns.get(c));
                    if (value == null && c == 0) tail.value(last, 0, "Total, all rows");
                    else excelCell(tail, last, c, value);
                }
                tail.range(last, 0, last, columns.size() - 1).style().bold().set();
                last++;
            }
            if (cut[0] > 0) {
                note[0] = cut[0] + " cells had more than " + String.format(Locale.ROOT, "%,d", MAX_EXCEL_TEXT)
                        + " characters, the most an Excel cell holds, and were cut. CSV keeps all of it.";
                tail.value(last + 1, 0, note[0]);
            }
            if (sheets[0] > 1) {
                String more = "The rows are on " + sheets[0] + " sheets of up to " + String.format(Locale.ROOT, "%,d", sheetRows) + " rows each.";
                note[0] = note[0] == null ? more : note[0] + " " + more;
            }
            workbook.finish();
            return count[0];
        }
    }

    /** Thrown to stop reading rows once a PDF has all it will print. */
    private static final class Enough extends RuntimeException {
        Enough() {
            super(null, null, false, false);
        }
    }

    private long pdf(Rows source, Shape shape, Path file, JobContext context, String[] note) throws IOException {
        PrintService print = printing.getIfAvailable();
        if (print == null) throw new BaobabValidationException("This server makes no PDF files. Export CSV or Excel instead.");
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean[] more = {false};
        try {
            source.stream(columns::addAll, row -> {
                if (rows.size() >= MAX_PDF_ROWS) {
                    more[0] = true;
                    throw new Enough();
                }
                rows.add(row);
            });
        } catch (RuntimeException stopped) {
            if (!stoppedEarly(stopped)) throw stopped;
        }
        context.checkActive();
        if (more[0]) {
            note[0] = "The PDF shows the first " + String.format(Locale.ROOT, "%,d", MAX_PDF_ROWS)
                    + " rows; more match. Export CSV or Excel for every row.";
        }
        Map<String, String> headings = new LinkedHashMap<>();
        List<String> names = headings(columns, shape);
        for (int i = 0; i < columns.size(); i++) headings.put(columns.get(i), names.get(i));
        try (OutputStream out = Files.newOutputStream(file)) {
            print.tablePdf(shape.title(), shape.filters(), columns, headings, rows, shape.totals(), note[0], out);
        }
        return rows.size();
    }

    private static boolean stoppedEarly(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof Enough) return true;
        }
        return false;
    }

    void notifyReady(String owner, ReportDefinition definition, String title, Written written) {
        UUID file = written.file();
        BaobabNotifications sender = notifications.getIfAvailable();
        if (sender == null || owner == null || !owner.contains("@")) return;
        try {
            var message = sender.notify(SystemEvents.REPORT_READY).to(Recipient.user(owner));
            if (definition != null) message.document(BaobabConstants.Resources.REPORT, definition.name());
            message.link("/api/core/files/" + file + "/download")
                    .data("report", title).data("format", label(written.format())).data("rows", written.rows())
                    .data("note", written.note() == null ? "" : written.note())
                    .source("system").key("report-ready:" + file)
                    .send();
        } catch (RuntimeException notifying) {
            LOG.warn("Could not tell {} that {} is ready: {}", owner, title, notifying.getMessage());
        }
    }

    private static void line(Writer out, List<String> cells) {
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) out.write(',');
                String cell = cells.get(i);
                if (cell.indexOf(',') >= 0 || cell.indexOf('"') >= 0 || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0) {
                    out.write('"');
                    out.write(cell.replace("\"", "\"\""));
                    out.write('"');
                } else {
                    out.write(cell);
                }
            }
            out.write("\r\n");
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** A value as CSV text; text a spreadsheet would run as a formula (=, +, -, @) starts with ' instead. */
    static String cell(Object value) {
        if (value == null) return "";
        if (value instanceof BigDecimal number) return number.toPlainString();
        if (value instanceof Number || value instanceof Boolean || value instanceof LocalDate || value instanceof LocalDateTime) return value.toString();
        String text = value.toString();
        return !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 ? "'" + text : text;
    }

    /** Writes one cell; true when its text was cut to fit. */
    private static boolean excelCell(Worksheet sheet, int row, int column, Object value) {
        if (value == null) return false;
        if (value instanceof Number number) {
            sheet.value(row, column, number);
            if (fractional(number)) sheet.style(row, column).format("#,##0.00").set();
        } else if (value instanceof Boolean flag) {
            sheet.value(row, column, flag);
        } else if (value instanceof LocalDate date) {
            sheet.value(row, column, date);
            sheet.style(row, column).format("yyyy-mm-dd").set();
        } else if (value instanceof LocalDateTime time) {
            sheet.value(row, column, time);
            sheet.style(row, column).format("yyyy-mm-dd hh:mm").set();
        } else {
            String text = value.toString();
            if (text.length() > MAX_EXCEL_TEXT) {
                sheet.value(row, column, text.substring(0, MAX_EXCEL_TEXT - 50) + " … [cut: an Excel cell holds 32,000 characters]");
                return true;
            }
            sheet.value(row, column, text);
        }
        return false;
    }

    private static boolean fractional(Number number) {
        if (number instanceof BigDecimal decimal) return decimal.stripTrailingZeros().scale() > 0
                && decimal.abs().compareTo(new BigDecimal("0.01")) >= 0;
        return (number instanceof Double || number instanceof Float) && Math.abs(number.doubleValue()) >= 0.01;
    }

    private static String label(Format format) {
        return format == Format.XLSX ? "Excel" : format.name();
    }

    private static String sheetName(String title) {
        return sheetName(title, 1);
    }

    /** Excel's sheet name: at most 31 characters; sheets after the first end in their number, kept when cut. */
    private static String sheetName(String title, int number) {
        String name = title.replaceAll("[\\\\/?*\\[\\]:]", " ").trim();
        if (name.isEmpty()) name = "Report";
        String suffix = number > 1 ? " " + number : "";
        return (name.length() + suffix.length() > 31 ? name.substring(0, 31 - suffix.length()) : name) + suffix;
    }

    private static String safe(String title) {
        String name = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return name.isEmpty() ? "report" : name.length() > 60 ? name.substring(0, 60) : name;
    }

    private static String extension(Format format) {
        return switch (format) {
            case CSV -> "csv";
            case XLSX -> "xlsx";
            case PDF -> "pdf";
        };
    }

    private static String contentType(Format format) {
        return switch (format) {
            case CSV -> "text/csv";
            case XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case PDF -> "application/pdf";
        };
    }
}
