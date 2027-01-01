package com.baobab.server.print;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.print.BaobabPrinting;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.Arrays;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Printing over REST, with the caller's own access. The HTML is served with a policy that runs no script and loads
 * nothing but its own data images, so it is safe to open directly or show in a sandboxed frame.
 */
@RestController
@RequestMapping("/api/print")
public class PrintController {

    static final String NO_SCRIPT = "default-src 'none'; img-src data:; style-src 'unsafe-inline'; sandbox allow-modals";

    private final BaobabPrinting printing;

    public PrintController(BaobabPrinting printing) {
        this.printing = printing;
    }

    /** The layouts the caller may choose for a document type, the default marked. */
    @GetMapping("/{documentType}/layouts")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public List<BaobabPrinting.Layout> layouts(@PathVariable String documentType) {
        return printing.layouts(documentType);
    }

    /** Emails the record's printout: {@code to}, optional {@code subject}, {@code message} and {@code layout}. */
    @PostMapping("/{documentType}/{name}/send")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public Map<String, String> send(@PathVariable String documentType, @PathVariable String name,
            @RequestBody Map<String, Object> body) {
        Object to = body.get("to");
        List<String> recipients = to instanceof List<?> list ? list.stream().map(String::valueOf).toList()
                : to == null ? List.of() : Arrays.stream(String.valueOf(to).split("[,;\\n]")).toList();
        String notification = printing.send(documentType, name,
                new BaobabPrinting.Sending(recipients, text(body, "subject"), text(body, "message"), text(body, "layout")));
        return Map.of("notification", notification);
    }

    /** A starter design for the document from its form, as Print Layout {@code design} JSON, for a new layout. */
    @GetMapping(value = "/{documentType}/design-from-form", produces = "application/json")
    @PreAuthorize("hasPermission('PrintLayout', 'WRITE') and hasPermission(#documentType, 'READ_RECORDS')")
    public String designFromForm(@PathVariable String documentType) {
        return printing.designFromForm(documentType);
    }

    /**
     * A Print Layout as typed in its form, printed with one record the caller may read, as HTML in JSON for a sandboxed
     * frame. For people who may change Print Layouts.
     */
    @PostMapping("/preview")
    @PreAuthorize("hasPermission('PrintLayout', 'WRITE')")
    public Map<String, String> preview(@RequestBody Map<String, Object> draft) {
        String documentType = text(draft, "document_type");
        String record = text(draft, "record");
        if (documentType.isBlank() || record.isBlank()) {
            throw new BaobabValidationException("Choose the document, and save a record of it, to preview a layout.");
        }
        Object margin = draft.get("margin_mm");
        BaobabPrinting.Draft layout = new BaobabPrinting.Draft(text(draft, "title"), text(draft, "paper"), text(draft, "orientation"),
                margin instanceof Number number ? number.intValue() : 15,
                text(draft, "header"), text(draft, "body"), text(draft, "footer"), text(draft, "styles"),
                draft.get("design") instanceof String design ? design
                        : draft.get("design") == null ? "" : BaobabJsonUtils.toJson(draft.get("design")),
                text(draft, "letterhead"));
        return Map.of("html", printing.preview(documentType, record, layout));
    }

    /** A Letterhead's header and footer as typed, on a sample page, as HTML in JSON for a sandboxed frame. */
    @PostMapping("/letterhead-preview")
    @PreAuthorize("hasPermission('Letterhead', 'WRITE')")
    public Map<String, String> letterheadPreview(@RequestBody Map<String, Object> draft) {
        return Map.of("html", printing.previewLetterhead(text(draft, "header"), text(draft, "footer")));
    }

    private static String text(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    /** The record printed with {@code layout} (its title), or the default: HTML by default, or {@code format=pdf}. */
    @GetMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<?> print(@PathVariable String documentType, @PathVariable String name,
            @RequestParam(required = false) String layout,
            @RequestParam(defaultValue = "html") String format,
            @RequestParam(defaultValue = "false") boolean download) {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl("private, no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        if ("pdf".equalsIgnoreCase(format)) {
            // Made before the response starts, so a refusal is an ordinary error, not half a file.
            byte[] pdf = printing.pdf(documentType, name, layout);
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDisposition((download ? ContentDisposition.attachment() : ContentDisposition.inline())
                    .filename(printing.fileName(documentType, name), StandardCharsets.UTF_8).build());
            return ResponseEntity.ok().headers(headers).body(pdf);
        }
        String html = printing.html(documentType, name, layout);
        headers.setContentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8));
        headers.set("Content-Security-Policy", NO_SCRIPT);
        return ResponseEntity.ok().headers(headers).body(html);
    }
}
