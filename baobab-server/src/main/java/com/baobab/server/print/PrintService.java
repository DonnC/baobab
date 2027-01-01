package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.print.BaobabPdfOptions;
import com.baobab.core.print.BaobabPdfRenderer;
import com.baobab.core.print.BaobabPrinting;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.BaobabDocumentResponseFormatter;
import com.baobab.server.branding.BrandingService;
import com.baobab.server.branding.BrandingView;
import com.baobab.server.template.SandboxedTemplates;
import freemarker.cache.ClassTemplateLoader;
import freemarker.core.HTMLOutputFormat;
import freemarker.template.Configuration;
import freemarker.template.Template;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Prints saved records for Desk, REST and apps ({@code Baobab.print()}). The record is read as the caller may read it;
 * its layout's templates run in the template sandbox with only plain values, and their output is capped. PDFs are made
 * a few at a time, so a burst of printing cannot take the server's memory.
 */
@Service
public class PrintService implements BaobabPrinting {

    /** Print HTML larger than this is refused. */
    static final int MAX_HTML = 6 * 1024 * 1024;
    /** PDFs made at the same time on one server; others wait up to {@link #WAIT_SECONDS}. */
    static final int AT_ONCE = 3;
    static final int WAIT_SECONDS = 20;
    private static final java.util.regex.Pattern ROLL = java.util.regex.Pattern.compile("<meta name=\"baobab-roll-width\" content=\"(\\d{2,3})\">");
    static final Set<String> PAPERS = Set.of("A4", "A5", "Letter", "Legal", "Receipt 80mm", "Receipt 58mm");

    /** The width of a receipt roll in mm, or 0 for sheets: a receipt prints as one page as long as its content. */
    static int rollWidth(String paper) {
        return switch (paper) {
            case "Receipt 80mm" -> 80;
            case "Receipt 58mm" -> 58;
            default -> 0;
        };
    }


    private final AuthorizedDocumentWriter writer;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabDocumentResponseFormatter formatter;
    private final PrintLinked linked;
    private final PrintHelpers helpers;
    private final BaobabRecordAccess recordAccess;
    private final BResourceRegistry registry;
    private final PrintModel models;
    private final PrintLayouts layouts;
    private final PrintDesign designs;
    private final ObjectProvider<com.baobab.core.workflow.BaobabWorkflows> workflows;
    private final BrandingService branding;
    private final Letterheads letterheads;
    private final ObjectProvider<BaobabPdfRenderer> renderer;
    private final Configuration page = pageConfiguration();
    private final Configuration sandbox = SandboxedTemplates.configuration(true);
    private final Semaphore rendering = new Semaphore(AT_ONCE);

    public PrintService(AuthorizedDocumentWriter writer, DocumentService<BaobabDocument> documents,
            BaobabDocumentResponseFormatter formatter, BaobabRecordAccess recordAccess, BResourceRegistry registry,
            PrintModel models, PrintLayouts layouts, BrandingService branding, ObjectProvider<BaobabPdfRenderer> renderer,
            PrintDesign designs, ObjectProvider<com.baobab.core.workflow.BaobabWorkflows> workflows, Letterheads letterheads,
            PrintLinked linked, PrintHelpers helpers) {
        this.linked = linked;
        this.helpers = helpers;
        this.letterheads = letterheads;
        this.designs = designs;
        this.workflows = workflows;
        this.writer = writer;
        this.documents = documents;
        this.formatter = formatter;
        this.recordAccess = recordAccess;
        this.registry = registry;
        this.models = models;
        this.layouts = layouts;
        this.branding = branding;
        this.renderer = renderer;
    }

    @Override
    public List<Layout> layouts(String documentType) {
        requireReadable(documentType);
        List<PrintLayouts.Saved> saved = layouts.forType(documentType);
        boolean anyDefault = saved.stream().anyMatch(PrintLayouts.Saved::isDefault);
        List<Layout> offered = new ArrayList<>();
        offered.add(new Layout(FORM, "From the form", !anyDefault, "A4", "portrait"));
        for (PrintLayouts.Saved layout : saved) {
            offered.add(new Layout(layout.title(), layout.title(), layout.isDefault(), layout.paper(), layout.orientation()));
        }
        return offered;
    }

    @Override
    public String html(String documentType, String name, String layout) {
        requireReadable(documentType);
        return render(documentType, name, layouts.choose(documentType, layout).orElse(PrintLayouts.Saved.FORM));
    }

    /** A layout as typed, not saved, printed with one record the caller may read: for the Print Layout form's Preview. */
    @Override
    public String preview(String documentType, String name, Draft typed) {
        String paper = typed.paper() != null && PAPERS.contains(typed.paper()) ? typed.paper() : "A4";
        PrintLayouts.Saved draft = new PrintLayouts.Saved(typed.title() == null ? "" : typed.title(), false, paper,
                "landscape".equalsIgnoreCase(typed.orientation()) ? "landscape" : "portrait",
                Math.max(5, Math.min(40, typed.marginMm() <= 0 ? 15 : typed.marginMm())),
                blank(typed.header()), blank(typed.body()), blank(typed.footer()), blank(typed.styles()).replace("</", ""),
                blank(typed.design()), blank(typed.letterhead()), null);
        return preview(documentType, name, draft);
    }

    private static String blank(String value) {
        return value == null ? "" : value;
    }

    String preview(String documentType, String name, PrintLayouts.Saved draft) {
        requireReadable(documentType);
        check(draft.header(), draft.body(), draft.footer());
        designs.check(documentType, draft.design());
        checkDesign(draft.design());
        return render(documentType, name, draft);
    }

    static final int MAX_SENT_TO = 20;
    private org.springframework.beans.factory.ObjectProvider<com.baobab.core.notification.BaobabNotifications> notifications;
    private org.springframework.beans.factory.ObjectProvider<com.baobab.server.notification.NotificationRecipients> people;
    private com.baobab.core.security.BaobabSecurityService security;

    @org.springframework.beans.factory.annotation.Autowired
    void setSending(org.springframework.beans.factory.ObjectProvider<com.baobab.core.notification.BaobabNotifications> notifications,
            org.springframework.beans.factory.ObjectProvider<com.baobab.server.notification.NotificationRecipients> people,
            com.baobab.core.security.BaobabSecurityService security) {
        this.notifications = notifications;
        this.people = people;
        this.security = security;
    }

    @Override
    public String send(String documentType, String name, Sending sending) {
        requireReadable(documentType);
        BaobabDocument record = writer.find(documentType, name).orElseThrow(() -> new BaobabNotFoundException(documentType, name));
        String layout = sending.layout() == null || sending.layout().isBlank() ? "" : sending.layout().trim();
        if (!layout.isEmpty()) layouts.choose(documentType, layout);
        List<String> to = (sending.to() == null ? List.<String>of() : sending.to()).stream()
                .map(value -> value == null ? "" : value.trim()).filter(value -> !value.isEmpty()).distinct().toList();
        if (to.isEmpty()) throw new com.baobab.core.exception.BaobabValidationException("To: add at least one person, role or email address.");
        if (to.size() > MAX_SENT_TO) {
            throw new com.baobab.core.exception.BaobabValidationException("To: send to at most " + MAX_SENT_TO + " at once; use a role for more.");
        }
        com.baobab.core.metadata.BResourceDefinition definition = registry.getRequired(documentType);
        List<com.baobab.core.notification.Recipient> recipients = new ArrayList<>();
        boolean outside = false;
        for (String entry : to) {
            if (entry.regionMatches(true, 0, "role:", 0, 5)) {
                recipients.add(com.baobab.core.notification.Recipient.role(entry.substring(5).trim()));
            } else if (!entry.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                throw new com.baobab.core.exception.BaobabValidationException("To: " + entry + " is not an email address or role:Name.");
            } else if (people.getObject().user(entry).isPresent()) {
                recipients.add(com.baobab.core.notification.Recipient.user(entry));
            } else {
                outside = true;
                recipients.add(com.baobab.core.notification.Recipient.email(entry));
            }
        }
        if (outside && !(definition.shareable() && security.hasDocumentPermission(documentType, com.baobab.core.security.BaobabRecordAccess.SHARE))) {
            throw new com.baobab.core.exception.BaobabPermissionDeniedException(
                    "Sending to an address outside Baobab needs the right to share " + definition.resourceLabel() + " records.");
        }
        String title = com.baobab.server.api.RecordTitle.of(definition, documents.toDocumentMap(documentType, record));
        com.baobab.core.notification.NotificationBuilder message = notifications.getObject()
                .notify(com.baobab.core.notification.SystemEvents.PRINTOUT).channels("email").to(recipients)
                .document(documentType, name).attachPrintout(layout)
                .data("sent_by", userName()).data("record", title).data("document_type", definition.resourceLabel());
        if (sending.subject() != null && !sending.subject().isBlank()) message.subject(cap(sending.subject().trim(), 240));
        if (sending.message() != null && !sending.message().isBlank()) {
            String text = cap(sending.message().trim(), 5000);
            message.text(text).body("<p>" + org.springframework.web.util.HtmlUtils.htmlEscape(text).replace("\n", "<br>") + "</p>");
        }
        return message.send();
    }

    private static String cap(String value, int length) {
        return value.length() > length ? value.substring(0, length) : value;
    }

    @Override
    public String designFromForm(String documentType) {
        requireReadable(documentType);
        return designs.fromForm(documentType);
    }

    private String render(String documentType, String name, PrintLayouts.Saved settings) {
        BaobabDocument record = writer.find(documentType, name)
                .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
        Map<String, Object> raw = documents.toDocumentMap(documentType, record);
        Map<String, Object> payload = formatter.format(documentType, new java.util.LinkedHashMap<>(raw));
        Map<String, Object> model = models.build(documentType, payload);
        // Fields of linked records, read only for the paths the layout names: ${linked.project.client}, {{ project.client }}.
        Map<String, Object> linkedValues = linked.read(documentType, raw,
                String.join("\n", settings.design(), settings.header(), settings.body(), settings.footer()));
        if (!linkedValues.isEmpty()) model.put("linked", linkedValues);
        model.put("branding", brand(letterheads.resolve(settings.letterhead())));
        model.put("printed", Map.of("at", com.baobab.core.Baobab.settings().regional().dateTime(java.time.Instant.now()), "by", userName()));
        // Who decided what, read only when the layout prints it: the journey checks the person may read the record.
        if (String.join("", settings.design(), settings.header(), settings.body(), settings.footer()).contains("approvals")) {
            model.put("approvals", approvals(documentType, name));
        }
        // A cancelled final record prints with CANCELLED across every page, whatever the layout, so a copy can't pass for valid.
        if (record.isCancelled()) model.put("stamp", "CANCELLED");
        Map<String, Object> pageModel = new LinkedHashMap<>(model);
        int roll = rollWidth(settings.paper());
        pageModel.put("page", roll > 0
                ? Map.of("paper", roll + "mm 297mm", "orientation", "", "margin", 3, "roll", true, "width", roll)
                : Map.of("paper", settings.paper(), "orientation", settings.orientation(), "margin", settings.margin()));
        Object safe = withHelpers(SandboxedTemplates.model(model),
                String.join("\n", settings.design(), settings.header(), settings.body(), settings.footer()));
        // A design's zones replace the layout's templates; an empty zone falls back to its template, then to the form's.
        boolean designed = PrintDesign.present(settings.design());
        pageModel.put("header", designed ? zone(settings, "header", model, safe) : run(settings.header(), safe, "header"));
        pageModel.put("body", designed ? zone(settings, "body", model, safe) : run(settings.body(), safe, "body"));
        pageModel.put("footer", designed ? zone(settings, "footer", model, safe) : run(settings.footer(), safe, "footer"));
        pageModel.put("styles", settings.styles() == null ? "" : settings.styles().replace("</", "<\\/"));
        return page(pageModel);
    }

    @Override
    public String previewLetterhead(String header, String footer) {
        if (!recordAccess.canReach(com.baobab.core.utils.BaobabConstants.Resources.LETTERHEAD, BaobabRecordAccess.WRITE)) {
            throw new BaobabPermissionDeniedException("You may not change letterheads.");
        }
        Map<String, Object> pageModel = new LinkedHashMap<>();
        pageModel.put("branding", brand(Letterheads.parts(header, footer)));
        pageModel.put("document", Map.of("label", "Letterhead", "name", "preview", "title", "Sample printout"));
        pageModel.put("printed", Map.of("at", com.baobab.core.Baobab.settings().regional().dateTime(java.time.Instant.now()), "by", userName()));
        pageModel.put("page", Map.of("paper", "A4", "orientation", "portrait", "margin", 15));
        pageModel.put("header", "");
        pageModel.put("footer", "");
        pageModel.put("styles", "");
        pageModel.put("body", "<p style=\"color:#6b7280\">The record prints here.</p>");
        return page(pageModel);
    }

    private String page(Map<String, Object> pageModel) {
        try {
            Template template = page.getTemplate("page.ftlh");
            Capped out = new Capped();
            template.process(SandboxedTemplates.model(pageModel), out);
            return PrintBarcodes.fill(out.toString());
        } catch (BaobabPrintException known) {
            throw known;
        } catch (Exception failed) {
            throw new BaobabPrintException(BaobabPrintException.Reason.FAILED,
                    "The page could not be put together: " + SandboxedTemplates.firstLine(failed.getMessage()), failed);
        }
    }

    @Override
    public void pdf(String documentType, String name, String layout, OutputStream out) {
        BaobabPdfRenderer pdf = renderer.getIfAvailable();
        if (pdf == null) {
            throw new BaobabPrintException(BaobabPrintException.Reason.NOT_INSTALLED,
                    "This server makes no PDF files: the baobab-pdf module is not installed. Print from the browser instead.");
        }
        String html = html(documentType, name, layout);
        boolean got = false;
        try {
            got = rendering.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS);
            if (!got) {
                throw new BaobabPrintException(BaobabPrintException.Reason.BUSY, "Many documents are being printed right now. Try again in a moment.");
            }
            // A receipt layout says its roll width in the page; the PDF is then one page as long as the receipt.
            java.util.regex.Matcher roll = ROLL.matcher(html);
            pdf.render(html, roll.find() ? BaobabPdfOptions.DEFAULT.withRoll(Integer.parseInt(roll.group(1))) : BaobabPdfOptions.DEFAULT, out);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabPrintException(BaobabPrintException.Reason.BUSY, "Printing was stopped. Try again.");
        } finally {
            if (got) rendering.release();
        }
    }

    private static String cell(Object value, String style) {
        boolean number = value instanceof Number;
        String text = value == null ? "" : number ? formatNumber((Number) value) : value.toString();
        return "<td style=\"" + style + "border-bottom:1px solid #e5e7eb;padding:3px 4px" + (number ? ";text-align:right" : "") + "\">"
                + escape(text) + "</td>";
    }

    private static String formatNumber(Number value) {
        java.math.BigDecimal decimal = value instanceof java.math.BigDecimal big ? big : new java.math.BigDecimal(value.toString());
        java.text.DecimalFormat format = new java.text.DecimalFormat(decimal.scale() > 0 && decimal.stripTrailingZeros().scale() > 0 ? "#,##0.00" : "#,##0",
                java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
        // Very small values (rates) keep their digits instead of reading 0.00.
        if (decimal.signum() != 0 && decimal.abs().compareTo(new java.math.BigDecimal("0.01")) < 0) return decimal.stripTrailingZeros().toPlainString();
        return format.format(decimal);
    }

    /**
     * A table of rows as a PDF on A4 with the default letterhead, for report exports: a heading, the column names and
     * the rows, every value escaped. Wide tables (more than 6 columns) print landscape. The caller bounds the rows.
     */
    public void tablePdf(String title, List<String> columns, List<Map<String, Object>> rows, String note, OutputStream out) {
        tablePdf(title, null, columns, Map.of(), rows, null, note, out);
    }

    /**
     * {@link #tablePdf(String, List, List, String, OutputStream)} with what a reader of a report needs: a line under the
     * heading (such as the filters used), a heading per column, and a last line of totals over every row. Numbers
     * show with thousands separators and at most two decimals.
     */
    public void tablePdf(String title, String subtitle, List<String> columns, Map<String, String> labels, List<Map<String, Object>> rows,
            Map<String, Object> totals, String note, OutputStream out) {
        BaobabPdfRenderer pdf = renderer.getIfAvailable();
        if (pdf == null) {
            throw new BaobabPrintException(BaobabPrintException.Reason.NOT_INSTALLED,
                    "This server makes no PDF files: the baobab-pdf module is not installed. Export CSV or Excel instead.");
        }
        StringBuilder body = new StringBuilder("<h2 style=\"margin:0 0 4px\">").append(escape(title)).append("</h2>");
        if (subtitle != null && !subtitle.isBlank()) {
            body.append("<p style=\"margin:0 0 8px;color:#4b5563;font-size:8.5pt\">").append(escape(subtitle)).append("</p>");
        }
        body.append("<table style=\"width:100%;border-collapse:collapse;font-size:9pt\"><thead><tr>");
        for (String column : columns) {
            String heading = labels == null ? column : labels.getOrDefault(column, column);
            body.append("<th style=\"text-align:left;border-bottom:1px solid #9ca3af;padding:3px 4px\">").append(escape(heading)).append("</th>");
        }
        body.append("</tr></thead><tbody>");
        for (Map<String, Object> row : rows) {
            body.append("<tr>");
            for (String column : columns) body.append(cell(row.get(column), ""));
            body.append("</tr>");
        }
        if (totals != null && !totals.isEmpty()) {
            body.append("<tr>");
            boolean first = true;
            for (String column : columns) {
                Object value = totals.get(column);
                body.append(value == null && first ? "<td style=\"border-top:2px solid #9ca3af;padding:3px 4px;font-weight:600\">Total, all rows</td>"
                        : cell(value, "border-top:2px solid #9ca3af;font-weight:600;"));
                first = false;
            }
            body.append("</tr>");
        }
        body.append("</tbody></table>");
        if (note != null && !note.isBlank()) body.append("<p style=\"color:#6b7280;font-size:8pt\">").append(escape(note)).append("</p>");
        Map<String, Object> pageModel = new LinkedHashMap<>();
        pageModel.put("branding", brand(letterheads.resolve(null)));
        pageModel.put("document", Map.of("label", "Report", "name", title, "title", title));
        pageModel.put("printed", Map.of("at", com.baobab.core.Baobab.settings().regional().dateTime(java.time.Instant.now()), "by", userName()));
        pageModel.put("page", Map.of("paper", "A4", "orientation", columns.size() > 6 ? "landscape" : "portrait", "margin", 12));
        pageModel.put("header", "");
        pageModel.put("footer", "");
        pageModel.put("styles", "");
        pageModel.put("body", body.toString());
        String html = page(pageModel);
        boolean got = false;
        try {
            got = rendering.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS);
            if (!got) throw new BaobabPrintException(BaobabPrintException.Reason.BUSY, "Many documents are being printed right now. Try again in a moment.");
            pdf.render(html, BaobabPdfOptions.DEFAULT, out);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabPrintException(BaobabPrintException.Reason.BUSY, "Printing was stopped. Try again.");
        } finally {
            if (got) rendering.release();
        }
    }

    private static String escape(String text) {
        return org.jsoup.nodes.Entities.escape(text);
    }

    /** The record's workflow decisions, oldest first, as printable rows; none when it has no workflow. */
    private List<Map<String, Object>> approvals(String documentType, String name) {
        com.baobab.core.workflow.BaobabWorkflows engine = workflows.getIfAvailable();
        if (engine == null) return List.of();
        List<Map<String, Object>> rows = new ArrayList<>();
        List<com.baobab.core.workflow.BaobabWorkflows.Step> steps = new ArrayList<>(engine.journey(documentType, name, 0).steps());
        steps.sort(java.util.Comparator.comparing(com.baobab.core.workflow.BaobabWorkflows.Step::entered));
        for (com.baobab.core.workflow.BaobabWorkflows.Step step : steps) {
            for (com.baobab.core.workflow.BaobabWorkflows.Decision decision : step.decisions()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("step", step.state());
                row.put("by", decision.name() == null || decision.name().isBlank() ? decision.by() : decision.name());
                row.put("action", decision.action() == null || decision.action().isBlank() ? decision.decision() : decision.action());
                row.put("reason", decision.reason() == null ? "" : decision.reason());
                row.put("at", decision.at() == null ? "" : com.baobab.core.Baobab.settings().regional().dateTime(decision.at()));
                row.put("revision", step.revision());
                rows.add(row);
            }
        }
        return rows;
    }

    private String zone(PrintLayouts.Saved settings, String zone, Map<String, Object> model, Object safe) {
        List<List<Map<String, Object>>> rows = designs.rows(settings.design(), zone, model);
        if (rows.isEmpty()) {
            String template = switch (zone) { case "header" -> settings.header(); case "footer" -> settings.footer(); default -> settings.body(); };
            return run(template, safe, zone);
        }
        for (List<Map<String, Object>> row : rows) {
            for (Map<String, Object> block : row) {
                if (block.get("template") instanceof String template) block.put("html", run(template, safe, zone));
            }
        }
        Map<String, Object> zoneModel = new LinkedHashMap<>(model);
        zoneModel.put("rows", rows);
        Capped out = new Capped();
        try {
            page.getTemplate("design.ftlh").process(SandboxedTemplates.model(zoneModel), out);
            return out.toString();
        } catch (BaobabPrintException known) {
            throw known;
        } catch (Exception invalid) {
            throw new BaobabPrintException(BaobabPrintException.Reason.INVALID_LAYOUT,
                    "The layout's " + zone + " design could not be printed: " + SandboxedTemplates.firstLine(invalid.getMessage()), invalid);
        }
    }

    /** Checks the HTML blocks of a design as the templates are checked. */
    void checkDesign(String design) {
        PrintDesign.templates(design).forEach((where, template) -> checkTemplate(template, where));
    }

    /** Checks a layout's templates against a model without data, for saving: syntax and unknown directives. */
    void check(String header, String body, String footer) {
        checkTemplate(header, "header");
        checkTemplate(body, "body");
        checkTemplate(footer, "footer");
    }

    private void checkTemplate(String source, String where) {
        for (String[] part : new String[][] {{source, where}}) {
            if (part[0] == null || part[0].isBlank()) continue;
            try {
                Template template = new Template(part[1], new StringReader(part[0]), sandbox);
                // A dry run with no record: missing values are expected, anything else (such as ?new) is refused now.
                freemarker.core.Environment run = template.createProcessingEnvironment(Map.of(), java.io.Writer.nullWriter());
                run.setTemplateExceptionHandler((failure, environment, out) -> {
                    if (!(failure instanceof freemarker.core.InvalidReferenceException)) throw failure;
                });
                run.process();
            } catch (IOException | freemarker.template.TemplateException invalid) {
                throw new BaobabPrintException(BaobabPrintException.Reason.INVALID_LAYOUT,
                        "The " + part[1] + " template has an error: " + SandboxedTemplates.firstLine(invalid.getMessage()), invalid);
            }
        }
    }

    private String run(String source, Object model, String part) {
        if (source == null || source.isBlank()) return "";
        try {
            Template template = new Template(part, new StringReader(source), sandbox);
            Capped out = new Capped();
            template.process(model, out);
            return out.toString();
        } catch (BaobabPrintException known) {
            throw known;
        } catch (Exception invalid) {
            throw new BaobabPrintException(BaobabPrintException.Reason.INVALID_LAYOUT,
                    "The layout's " + part + " could not be printed: " + SandboxedTemplates.firstLine(invalid.getMessage()), invalid);
        }
    }

    /** record() and amountInWords() beside the record's values; record() only when the layout calls it. */
    @SuppressWarnings("unchecked")
    private Object withHelpers(Object safe, String layoutText) {
        Map<String, Object> withHelpers = new LinkedHashMap<>((Map<String, Object>) safe);
        withHelpers.putAll(helpers.forPrintout(layoutText));
        return withHelpers;
    }

    private void requireReadable(String documentType) {
        registry.find(documentType).orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
        if (registry.isTableRows(documentType) || !recordAccess.canReach(documentType, BaobabRecordAccess.READ)) {
            throw new BaobabPermissionDeniedException("You may not print " + documentType + " records.");
        }
    }

    /** Baobab's logo, small enough to embed in every printout. */
    private static final String BAOBAB_LOGO = baobabLogo();

    private static String baobabLogo() {
        try (var in = new org.springframework.core.io.ClassPathResource("baobab/print/baobab-logo.png").getInputStream()) {
            return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (java.io.IOException missing) {
            return "";
        }
    }

    /** Baobab green, as Desk uses when Branding sets no colour. */
    static final String DEFAULT_BRAND_COLOR = "#16895A";

    private Map<String, Object> brand(Letterheads.Parts letterhead) {
        String workspace = TenantContext.requireTenantId();
        BrandingView view = branding.resolve(workspace);
        Map<String, Object> brand = new LinkedHashMap<>();
        brand.put("name", view.productName() == null ? "Baobab" : view.productName());
        String color = view.brandColor();
        brand.put("color", color != null && color.matches("#[0-9A-Fa-f]{3,8}") ? color : DEFAULT_BRAND_COLOR);
        // Without a Branding logo, a workspace still named Baobab prints Baobab's own; a renamed one prints none.
        brand.put("logo", branding.logoDataUri(workspace).orElseGet(() -> "Baobab".equals(brand.get("name")) ? BAOBAB_LOGO : ""));
        String logo = String.valueOf(brand.get("logo"));
        String product = org.jsoup.nodes.Entities.escape(String.valueOf(brand.get("name")));
        String brandColor = String.valueOf(brand.get("color"));
        brand.put("header_html", fill(letterhead.header(), logo, product, brandColor));
        brand.put("footer_html", fill(letterhead.footer(), logo, product, brandColor));
        brand.put("letterhead", letterhead.headerReplacesBrand());
        return brand;
    }

    /** A letterhead with the workspace's logo, name and colour put in; an image whose logo is missing is left out. */
    private static String fill(String html, String logo, String product, String color) {
        if (html == null || html.isEmpty()) return "";
        String withLogo = logo.isEmpty() ? html.replaceAll("<img[^>]*\\{\\{\\s*branding\\.logo\\s*}}[^>]*>", "")
                : Letterheads.LOGO.matcher(html).replaceAll(java.util.regex.Matcher.quoteReplacement(logo));
        String named = Letterheads.NAME.matcher(withLogo).replaceAll(java.util.regex.Matcher.quoteReplacement(product));
        return Letterheads.COLOR.matcher(named).replaceAll(java.util.regex.Matcher.quoteReplacement(color));
    }

    private static String userName() {
        BaobabLocal.Context context = BaobabLocal.get();
        if (context == null) return "";
        String name = context.getUserName();
        if (name != null && !name.isBlank() && !name.equals(context.getUserEmail())) return name;
        return context.getUserEmail() == null ? "" : context.getUserEmail();
    }

    private static Configuration pageConfiguration() {
        Configuration configuration = SandboxedTemplates.configuration(true);
        configuration.setTemplateLoader(new ClassTemplateLoader(PrintService.class, "/baobab/print"));
        configuration.setOutputFormat(HTMLOutputFormat.INSTANCE);
        return configuration;
    }

    /** Refuses output past {@link #MAX_HTML} characters. */
    private static final class Capped extends StringWriter {
        @Override public void write(String text, int offset, int length) { check(length); super.write(text, offset, length); }
        @Override public void write(char[] chars, int offset, int length) { check(length); super.write(chars, offset, length); }
        @Override public void write(int c) { check(1); super.write(c); }

        private void check(int more) {
            if (getBuffer().length() + more > MAX_HTML) {
                throw new BaobabPrintException(BaobabPrintException.Reason.TOO_LARGE,
                        "The printout is larger than " + (MAX_HTML / 1024 / 1024) + " MB. Print fewer rows, or a report of them.");
            }
        }
    }
}
