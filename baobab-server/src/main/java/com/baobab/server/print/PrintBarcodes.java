package com.baobab.server.print;

import com.baobab.core.barcode.BaobabBarcode;
import com.baobab.core.exception.BaobabValidationException;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns {@code <img data-barcode="qr" data-value="..." data-size="25">} in a printout into a drawn code, so templates,
 * letterheads and design blocks share one way of printing QR codes and barcodes:
 * <ul>
 *   <li>{@code data-barcode}: qr, data_matrix, pdf_417, code_128, code_39, ean_13, ean_8, upc_a or itf;</li>
 *   <li>{@code data-value}: what it holds; an empty value prints nothing;</li>
 *   <li>{@code data-size}: width in millimetres (QR 30, bars 60 by default); {@code data-height} for bars (15);</li>
 *   <li>{@code data-color}: such as #111827; {@code data-label="true"} prints the value under bars.</li>
 * </ul>
 * Attributes may use double or single quotes. A code that cannot be made prints a short reason in its place rather than
 * stopping the printout; past {@link #MAX_PER_PRINTOUT} codes, a line says how many were not drawn.
 */
final class PrintBarcodes {

    static final int MAX_PER_PRINTOUT = 500;
    private static final int DOTS_PER_MM = 12;
    private static final Pattern TAG = Pattern.compile("<img\\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*?\\bdata-barcode\\s*=\\s*(?:\"[^\"]*\"|'[^']*')(?:[^>\"']|\"[^\"]*\"|'[^']*')*>",
            Pattern.CASE_INSENSITIVE);
    /** An attribute in double or single quotes. */
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z][a-zA-Z0-9-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    private PrintBarcodes() { }

    static String fill(String html) {
        if (html == null || !html.contains("data-barcode")) return html;
        Matcher tags = TAG.matcher(html);
        StringBuilder out = new StringBuilder(html.length());
        int count = 0;
        int noteAt = -1;
        while (tags.find()) {
            String replacement = ++count > MAX_PER_PRINTOUT ? "" : draw(attributes(tags.group()));
            tags.appendReplacement(out, Matcher.quoteReplacement(replacement));
            if (count == MAX_PER_PRINTOUT + 1) noteAt = out.length();
        }
        tags.appendTail(out);
        if (noteAt >= 0) {
            out.insert(noteAt, "<p style=\"color:#b91c1c;font-size:9pt\">" + (count - MAX_PER_PRINTOUT)
                    + " more codes were not drawn: a printout draws at most " + MAX_PER_PRINTOUT + ".</p>");
        }
        return out.toString();
    }

    private static String draw(Map<String, String> attributes) {
        String value = unescape(attributes.getOrDefault("data-value", "")).trim();
        if (value.isEmpty()) return "";
        try {
            BaobabBarcode code = BaobabBarcode.of(BaobabBarcode.Format.parse(attributes.get("data-barcode")), value);
            boolean square = code.format().square();
            double width = millimetres(attributes.get("data-size"), square ? 30 : 60);
            double height = square ? width : millimetres(attributes.get("data-height"), 15);
            code.width(dots(width)).height(dots(height));
            String color = attributes.get("data-color");
            if (color != null && !color.isBlank()) code.color(color);
            String image = "<img src=\"" + code.dataUri() + "\" alt=\"\" style=\"width:" + width + "mm;height:" + height + "mm\"/>";
            if (square || !"true".equalsIgnoreCase(attributes.get("data-label"))) return image;
            return "<span style=\"display:inline-block;text-align:center\">" + image
                    + "<br/><span style=\"font-size:8pt;letter-spacing:1px\">" + escape(value) + "</span></span>";
        } catch (BaobabValidationException refused) {
            return "<span style=\"color:#b91c1c;font-size:8pt\">" + escape(refused.getMessage()) + "</span>";
        }
    }

    private static double millimetres(String text, double fallback) {
        try {
            double value = text == null || text.isBlank() ? fallback : Double.parseDouble(text.trim());
            return Math.max(5, Math.min(160, value));
        } catch (NumberFormatException wrong) {
            return fallback;
        }
    }

    private static int dots(double millimetres) {
        return (int) Math.max(16, Math.min(BaobabBarcode.MAX_PIXELS, Math.round(millimetres * DOTS_PER_MM)));
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> found = new HashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(tag);
        while (matcher.find()) found.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2) != null ? matcher.group(2) : matcher.group(3));
        return found;
    }

    private static String unescape(String text) {
        return text.replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&amp;", "&");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
