package com.baobab.server.report;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobResult;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.report.BaobabReporting.Format;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.files.BaobabFileService;
import com.baobab.server.print.PrintService;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Exports a report as CSV, Excel or PDF in a background job, as the person who asked: the file is stored privately for
 * them, the run is recorded on the report's activity, and they are told in their Baobab inbox (and any other channel set
 * up) with a link to the file. Rows are written as they arrive, so a large export never sits in memory.
 */
@Component(ReportExports.BEAN)
public class ReportExports {
    static final String BEAN = "baobabReportExports";
    /** Most rows a PDF prints; a longer report says so at its end. Use CSV or Excel for everything. */
    static final int MAX_PDF_ROWS = 5_000;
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
        return write(context, owner, title, export.format(), export.rows(), (format, rows, fileId, seconds) -> {
            Baobab.activity().event("list.exported").label(title + " exported as " + label(format))
                    .detail("document_type", export.documentType()).detail("format", format.name()).detail("rows", rows)
                    .detail("seconds", seconds).detail("filters", export.filters()).detail("file", fileId.toString()).record();
            notifyReady(owner, null, title, format, rows, fileId);
        });
    }

    @FunctionalInterface
    private interface Finished {
        void done(Format format, long rows, UUID file, long seconds);
    }

    @SuppressWarnings("unchecked")
    private JobResult run(JobContext context, String owner) {
        Map<String, Object> args = context.arguments();
        String report = String.valueOf(args.get("report"));
        Format format = Format.valueOf(String.valueOf(args.get("format")));
        Map<String, Object> filters = args.get("filters") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        ReportDefinition definition = reports.load(report);
        Map<String, Object> values = reports.checked(definition, filters);
        String title = definition.title().isEmpty() ? "Report" : definition.title();
        return write(context, owner, title, format, (header, row) -> reports.stream(definition, values, header, row), (done, rows, id, seconds) -> {
            Baobab.activity().event("report.exported").about(reports.document(report))
                    .detail("format", done.name()).detail("rows", rows).detail("seconds", seconds)
                    .detail("filters", values).detail("file", id.toString()).record();
            notifyReady(owner, definition, title, done, rows, id);
        });
    }

    private JobResult write(JobContext context, String owner, String title, Format format, Rows source, Finished finished) {
        long started = System.nanoTime();
        Path file = null;
        try {
            file = Files.createTempFile("baobab-report-", "." + extension(format));
            long rows = switch (format) {
                case CSV -> csv(source, file, context);
                case XLSX -> excel(source, file, title, context);
                case PDF -> pdf(source, file, title, context);
            };
            String fileName = safe(title) + "-" + LocalDateTime.now().format(STAMP) + "." + extension(format);
            UUID id = UUID.fromString(files.storeGeneratedPrivate(fileName, contentType(format), file).fileId());
            finished.done(format, rows, id, (System.nanoTime() - started) / 1_000_000_000L);
            return JobResult.file(id);
        } catch (IOException failed) {
            throw new UncheckedIOException("The export could not be written: " + failed.getMessage(), failed);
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

    private long csv(Rows source, Path file, JobContext context) throws IOException {
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write('\uFEFF'); // so Excel reads the file as UTF-8
            List<String> columns = new ArrayList<>();
            long[] count = {0};
            source.stream(header -> {
                columns.addAll(header);
                line(out, header);
            }, row -> {
                List<String> cells = new ArrayList<>(columns.size());
                for (String column : columns) cells.add(cell(row.get(column)));
                line(out, cells);
                if (++count[0] % 5_000 == 0) context.checkActive();
            });
            return count[0];
        }
    }

    private long excel(Rows source, Path file, String title, JobContext context) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); Workbook workbook = new Workbook(out, "Baobab", "1.0")) {
            Worksheet sheet = workbook.newWorksheet(sheetName(title));
            List<String> columns = new ArrayList<>();
            long[] count = {0};
            source.stream(header -> {
                columns.addAll(header);
                for (int c = 0; c < header.size(); c++) sheet.value(0, c, header.get(c));
                if (!header.isEmpty()) {
                    sheet.range(0, 0, 0, header.size() - 1).style().bold().fillColor("F3F4F6").set();
                    sheet.freezePane(0, 1);
                }
            }, row -> {
                int r = (int) ++count[0];
                for (int c = 0; c < columns.size(); c++) excelCell(sheet, r, c, row.get(columns.get(c)));
                if (r % 1_000 == 0) {
                    try {
                        sheet.flush();
                    } catch (IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                    context.checkActive();
                }
            });
            workbook.finish();
            return count[0];
        }
    }

    private long pdf(Rows source, Path file, String title, JobContext context) throws IOException {
        PrintService print = printing.getIfAvailable();
        if (print == null) throw new BaobabValidationException("This server makes no PDF files. Export CSV or Excel instead.");
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        long[] count = {0};
        source.stream(columns::addAll, row -> {
            if (++count[0] <= MAX_PDF_ROWS) rows.add(row);
        });
        context.checkActive();
        String note = count[0] > MAX_PDF_ROWS
                ? (count[0] - MAX_PDF_ROWS) + " more rows were not printed: a PDF prints at most " + MAX_PDF_ROWS + ". Export CSV or Excel for every row."
                : null;
        try (OutputStream out = Files.newOutputStream(file)) {
            print.tablePdf(title, columns, rows, note, out);
        }
        return count[0];
    }

    private void notifyReady(String owner, ReportDefinition definition, String title, Format format, long rows, UUID file) {
        BaobabNotifications sender = notifications.getIfAvailable();
        if (sender == null || owner == null || !owner.contains("@")) return;
        try {
            var message = sender.notify(SystemEvents.REPORT_READY).to(Recipient.user(owner));
            if (definition != null) message.document(BaobabConstants.Resources.REPORT, definition.name());
            message.link("/api/core/files/" + file + "/download")
                    .data("report", title).data("format", label(format)).data("rows", rows)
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

    private static void excelCell(Worksheet sheet, int row, int column, Object value) {
        if (value == null) return;
        if (value instanceof Number number) {
            sheet.value(row, column, number);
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
            sheet.value(row, column, text.length() > 32_000 ? text.substring(0, 32_000) : text);
        }
    }

    private static String label(Format format) {
        return format == Format.XLSX ? "Excel" : format.name();
    }

    private static String sheetName(String title) {
        String name = title.replaceAll("[\\\\/?*\\[\\]:]", " ").trim();
        return name.isEmpty() ? "Report" : name.length() > 31 ? name.substring(0, 31) : name;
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
