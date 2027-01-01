package com.baobab.core.print;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Printing a saved record, for any app: as print HTML, which a browser prints, or as a PDF made on the server. Every
 * read is the caller's own: their record limits and field rules apply, and fields they may not see never print. A
 * record prints from its form, section by section, unless a Print Layout for its type says otherwise.
 *
 * <pre>{@code
 * byte[] pdf = Baobab.print().pdf("Invoice", "INV-0042", null);       // the type's default layout
 * String html = Baobab.print().html("Invoice", "INV-0042", "Standard Invoice");
 * }</pre>
 */
public interface BaobabPrinting {

    /** A layout the caller may choose for a document type; {@code name} is null for the layout made from the form. */
    /** The layout name that always means the record's own form, even when the type has a default Print Layout. */
    String FORM = "form";

    record Layout(String name, String title, boolean isDefault, String paper, String orientation) {}

    /**
     * An unsaved Print Layout, for editors that show a preview while someone types: the same parts as a Print Layout.
     * {@code design} is the blocks as JSON; {@code letterhead} a Letterhead's id, or empty for the default.
     */
    record Draft(String title, String paper, String orientation, int marginMm, String header, String body, String footer,
                 String styles, String design, String letterhead) {}

    /**
     * Prints record {@code name} with an unsaved layout, as HTML, checked as a saved layout would be. The caller needs
     * read access to the record; deciding who may design layouts is the caller's own check.
     */
    String preview(String documentType, String name, Draft draft);

    /** The layouts offered for {@code documentType}: the form's own first, then enabled Print Layouts for it. */
    List<Layout> layouts(String documentType);

    /** The record as complete print HTML, with {@code layout} (a Print Layout's name), or the default when null. */
    String html(String documentType, String name, String layout);

    /**
     * A starter design for {@code documentType}, as Print Layout {@code design} JSON: each section's heading, its fields
     * in its columns, and its tables. Save it on a layout and change it from there.
     */
    String designFromForm(String documentType);

    /** Writes the record's PDF to {@code out}. Needs a {@link BaobabPdfRenderer}. */
    void pdf(String documentType, String name, String layout, OutputStream out);

    /**
     * A letterhead's header and footer, as they would print, on a sample A4 page: for showing one before saving it.
     * Needs permission to change Letterheads.
     */
    String previewLetterhead(String header, String footer);

    /** The record's PDF in memory, for small documents; use {@link #pdf(String, String, String, OutputStream)} for large. */
    default byte[] pdf(String documentType, String name, String layout) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pdf(documentType, name, layout, out);
        return out.toByteArray();
    }

    /**
     * What {@link #send} sends: {@code to} holds up to 20 email addresses of people in Baobab, {@code role:Name}
     * entries or outside addresses. Subject and message are optional; the layout is a title, or null for the default.
     */
    record Sending(List<String> to, String subject, String message, String layout) {}

    /**
     * Emails the record's PDF printout. Each person gets it as they may see the record; outside addresses need the
     * caller to be allowed to share the record. Returns the notification's name, to follow its deliveries.
     */
    String send(String documentType, String name, Sending sending);

    /** A suggested file name, such as {@code Invoice-INV-0042.pdf}. */
    default String fileName(String documentType, String name) {
        String safe = (documentType + "-" + name).replaceAll("[^A-Za-z0-9._-]+", "-");
        return (safe.length() > 120 ? safe.substring(0, 120) : safe) + ".pdf";
    }
}
