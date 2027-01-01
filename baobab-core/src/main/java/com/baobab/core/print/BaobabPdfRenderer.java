package com.baobab.core.print;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

/**
 * Turns HTML into a PDF, for printing records and for any app's own documents: {@code Baobab.pdf().render(html, out)}.
 * The optional {@code baobab-pdf} module supplies one built on OpenHTMLtoPDF; a deployment may declare its own bean
 * instead. Without any, records still print from the browser, but no PDF files are made on the server.
 *
 * <p>The HTML should be complete and self-contained: paper and margins in its {@code @page} rule, images as
 * {@code data:} URIs. The renderer loads nothing from the network or the disk, so a template cannot make the server
 * fetch an address or read a file.
 */
public interface BaobabPdfRenderer {
    /** Writes the PDF for {@code html} to {@code out}; throws {@code BaobabPrintException} when it cannot. */
    default void render(String html, OutputStream out) {
        render(html, BaobabPdfOptions.DEFAULT, out);
    }

    /** As {@link #render(String, OutputStream)}, with {@code options}. */
    void render(String html, BaobabPdfOptions options, OutputStream out);

    /** The PDF in memory, for small documents. */
    default byte[] render(String html) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        render(html, out);
        return out.toByteArray();
    }
}
