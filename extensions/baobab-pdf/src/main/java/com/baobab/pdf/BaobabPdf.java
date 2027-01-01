package com.baobab.pdf;

import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.print.BaobabPdfOptions;
import com.baobab.core.print.BaobabPdfRenderer;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.outputdevice.helper.RenderLimits;
import com.openhtmltopdf.pdfboxout.PdfBoxRenderer;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.IOException;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Baobab's PDF renderer: OpenHTMLtoPDF 1.5 on PDFBox 3. Apps use it through {@code Baobab.pdf()}; an app that depends
 * on baobab-pdf can also take {@link #builder()} for any OpenHTMLtoPDF feature (bookmarks, PDF/A, an SVG or barcode
 * drawer) with Baobab's safe defaults already set, and use PDFBox itself to merge, split or stamp PDFs.
 *
 * <p>Safe defaults: nothing is loaded from outside the document (every address but {@code data:} is refused, before
 * and after it resolves), at most {@value #MAX_PAGES} pages, images of at most 50 million pixels and 16 MB.
 * Fonts: the built-in PDF fonts cover Western European text. For other scripts, put TrueType ({@code .ttf}) files in
 * the folder named by {@code baobab.pdf.fonts}; each is offered under its file name, so {@code NotoSans-Regular.ttf}
 * is {@code font-family: "NotoSans-Regular"}.
 */
@Component
public class BaobabPdf implements BaobabPdfRenderer {

    private static final Logger log = LoggerFactory.getLogger(BaobabPdf.class);
    public static final int MAX_PAGES = 2_000;
    private static final int ROLL_MARGIN_MM = 3;
    /** The longest receipt: 5 m of roll. */
    private static final int ROLL_MEASURE_MM = 5_000;

    private final List<File> fonts;

    public BaobabPdf(@Value("${baobab.pdf.fonts:}") String fontFolder) {
        this.fonts = fonts(fontFolder);
    }

    /** Reads ordinary HTML (as browsers do) into the document OpenHTMLtoPDF takes. */
    public static org.w3c.dom.Document parse(String html) {
        return W3CDom.convert(Jsoup.parse(html == null ? "" : html));
    }

    /**
     * A builder with Baobab's defaults: outside resources refused, page and image limits, the configured fonts and
     * Baobab as the producer. Add the document and output, any other options, then {@code run()}:
     * <pre>{@code
     * PdfRendererBuilder builder = baobabPdf.builder();
     * builder.withW3cDocument(BaobabPdf.parse(html), null);
     * builder.toStream(out);
     * builder.run();
     * }</pre>
     */
    public PdfRendererBuilder builder() {
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.useExternalResourceAccessControl((uri, type) -> isData(uri), ExternalResourceControlPriority.RUN_BEFORE_RESOLVING_URI);
        builder.useExternalResourceAccessControl((uri, type) -> isData(uri), ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI);
        builder.useUriResolver((base, uri) -> isData(uri) ? uri : null);
        builder.useRenderLimits(RenderLimits.DEFAULT.withMaxPageCount(MAX_PAGES)
                .withMaxResourceSize(16L * 1024 * 1024).withMaxImagePixels(50_000_000L));
        builder.withProducer("Baobab");
        for (File font : fonts) {
            String name = font.getName();
            builder.useFont(font, name.substring(0, name.length() - 4));
        }
        return builder;
    }

    @Override
    public void render(String html, BaobabPdfOptions options, OutputStream out) {
        BaobabPdfOptions chosen = options == null ? BaobabPdfOptions.DEFAULT : options;
        try {
            PdfRendererBuilder builder = builder();
            if (chosen.maxPages() > 0) {
                builder.useRenderLimits(RenderLimits.DEFAULT.withMaxPageCount(Math.min(chosen.maxPages(), MAX_PAGES))
                        .withMaxResourceSize(16L * 1024 * 1024).withMaxImagePixels(50_000_000L));
            }
            if (chosen.accessible()) builder.usePdfUaAccessibility(true);
            builder.withW3cDocument(parse(chosen.rollWidthMm() > 0 ? rolled(html, chosen.rollWidthMm()) : html), null);
            builder.toStream(out);
            builder.run();
        } catch (BaobabPrintException known) {
            throw known;
        } catch (Exception failed) {
            throw new BaobabPrintException(BaobabPrintException.Reason.FAILED,
                    "The PDF could not be made: " + firstLine(failed.getMessage()), failed);
        }
    }

    /** Roll paper: lays the page out once on a very long page to measure it, then sizes the page to the content. */
    private String rolled(String html, int widthMm) throws IOException {
        PdfRendererBuilder measuring = builder();
        measuring.withW3cDocument(parse(withPage(html, widthMm, ROLL_MEASURE_MM)), null);
        double contentMm;
        PdfBoxRenderer renderer = measuring.buildPdfRenderer();
        try {
            renderer.layout();
            // Layout lengths are in dots, a set number per CSS pixel; 96 pixels make an inch.
            contentMm = renderer.getRootBox().getHeight() / (double) renderer.getSharedContext().getDotsPerPixel() * 25.4 / 96;
        } finally {
            renderer.close();
        }
        return withPage(html, widthMm, (int) Math.min(ROLL_MEASURE_MM, Math.ceil(contentMm + 2 * ROLL_MARGIN_MM + 2)));
    }

    private static String withPage(String html, int widthMm, int heightMm) {
        String rule = "<style>@page { size: " + widthMm + "mm " + heightMm + "mm; margin: " + ROLL_MARGIN_MM + "mm; }</style>";
        int head = html.toLowerCase(Locale.ROOT).lastIndexOf("</head>");
        return head < 0 ? rule + html : html.substring(0, head) + rule + html.substring(head);
    }

    private static boolean isData(String uri) {
        return uri != null && uri.regionMatches(true, 0, "data:", 0, 5);
    }

    private static List<File> fonts(String folder) {
        List<File> found = new ArrayList<>();
        if (folder == null || folder.isBlank()) return found;
        File[] files = new File(folder.trim()).listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".ttf"));
        if (files == null) {
            log.warn("baobab.pdf.fonts names {}, which is not a folder; PDFs use the built-in fonts", folder);
            return found;
        }
        for (File file : files) if (file.isFile() && file.length() < 40L * 1024 * 1024) found.add(file);
        return found;
    }

    private static String firstLine(String message) {
        if (message == null) return "unknown error";
        String line = message.strip().split("\\R", 2)[0];
        return line.length() > 200 ? line.substring(0, 199) + "…" : line;
    }
}
