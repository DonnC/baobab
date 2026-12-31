package com.baobab.core.barcode;

import com.baobab.core.exception.BaobabValidationException;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A QR code or barcode, made in a line:
 * <pre>{@code
 * byte[] png = BaobabBarcode.qr("https://example.com/r/INV-1").size(240).png();
 * String svg = BaobabBarcode.of(BaobabBarcode.Format.CODE_128, "INV-000123").height(60).svg();
 * String src = BaobabBarcode.qr(text).color("#1f2937").dataUri();   // for an <img src>
 * }</pre>
 * Each builder is used once, by one thread. Text is at most {@value #MAX_TEXT} characters and an image at most
 * {@value #MAX_PIXELS} pixels a side. Text the format cannot hold, such as letters in an EAN-13, is refused with a
 * {@link BaobabValidationException} that says why.
 */
public final class BaobabBarcode {

    public static final int MAX_TEXT = 2000;
    public static final int MAX_PIXELS = 2000;
    private static final Pattern COLOR = Pattern.compile("#?[0-9a-fA-F]{6}");

    /** The kinds of code that can be made. */
    public enum Format {
        QR(BarcodeFormat.QR_CODE, true), DATA_MATRIX(BarcodeFormat.DATA_MATRIX, true), PDF_417(BarcodeFormat.PDF_417, false),
        CODE_128(BarcodeFormat.CODE_128, false), CODE_39(BarcodeFormat.CODE_39, false), EAN_13(BarcodeFormat.EAN_13, false),
        EAN_8(BarcodeFormat.EAN_8, false), UPC_A(BarcodeFormat.UPC_A, false), ITF(BarcodeFormat.ITF, false);

        private final BarcodeFormat zxing;
        private final boolean square;

        Format(BarcodeFormat zxing, boolean square) { this.zxing = zxing; this.square = square; }

        /** True for codes drawn as a square of dots (QR, Data Matrix); false for bars. */
        public boolean square() { return square; }

        /** Reads a name such as {@code qr}, {@code code128}, {@code CODE_128} or {@code ean-13}. */
        public static Format parse(String name) {
            String key = name == null ? "" : name.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
            for (Format format : values()) if (format.name().replace("_", "").equals(key)) return format;
            if ("QRCODE".equals(key)) return QR;
            throw new BaobabValidationException("Barcode format " + name + " is not known. Use one of qr, data_matrix, pdf_417, "
                    + "code_128, code_39, ean_13, ean_8, upc_a or itf.");
        }
    }

    /** How much of a QR code can be damaged and still read: low 7%, medium 15%, quartile 25%, high 30%. */
    public enum Level { LOW, MEDIUM, QUARTILE, HIGH }

    private final Format format;
    private final String text;
    private int width;
    private int height;
    private int margin = -1;
    private int foreground = 0x000000;
    private int background = 0xFFFFFF;
    private Level level = Level.MEDIUM;

    private BaobabBarcode(Format format, String text) {
        if (format == null) throw new BaobabValidationException("Choose a barcode format.");
        if (text == null || text.isEmpty()) throw new BaobabValidationException("A barcode needs text to hold.");
        if (text.length() > MAX_TEXT) throw new BaobabValidationException("A barcode holds at most " + MAX_TEXT + " characters.");
        this.format = format;
        this.text = text;
        this.width = format.square ? 200 : 300;
        this.height = format.square ? 200 : 80;
    }

    public static BaobabBarcode of(Format format, String text) { return new BaobabBarcode(format, text); }

    public static BaobabBarcode qr(String text) { return new BaobabBarcode(Format.QR, text); }

    /** Width and height in pixels; for bars it sets the width and keeps the height. */
    public BaobabBarcode size(int pixels) {
        width = pixels(pixels);
        if (format.square) height = width;
        return this;
    }

    public BaobabBarcode width(int pixels) { width = pixels(pixels); return this; }

    public BaobabBarcode height(int pixels) { height = pixels(pixels); return this; }

    /** The quiet space around the code, in dots (QR, Data Matrix) or bar widths; by default the format's own. */
    public BaobabBarcode margin(int modules) {
        if (modules < 0 || modules > 20) throw new BaobabValidationException("A barcode margin is 0 to 20.");
        margin = modules;
        return this;
    }

    /** The colour of the bars or dots, such as {@code #111827}. */
    public BaobabBarcode color(String hex) { foreground = color(hex, "colour"); return this; }

    /** The colour behind them, such as {@code #ffffff}. */
    public BaobabBarcode background(String hex) { background = color(hex, "background"); return this; }

    /** For QR codes only: how much damage it survives. Higher holds less text. */
    public BaobabBarcode level(Level level) { this.level = level == null ? Level.MEDIUM : level; return this; }

    public Format format() { return format; }

    public String text() { return text; }

    /** A PNG image of the requested size. */
    public byte[] png() {
        BitMatrix matrix = encode(width, height);
        BufferedImage image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) image.setRGB(x, y, matrix.get(x, y) ? foreground : background);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return out.toByteArray();
    }

    /** An SVG drawing that stays sharp at any size; its width and height attributes are the requested pixels. */
    public String svg() {
        BitMatrix matrix = encode(0, 0);
        int rows = format.square || format == Format.PDF_417 ? matrix.getHeight() : 1;
        StringBuilder path = new StringBuilder();
        for (int y = 0; y < rows; y++) {
            int x = 0;
            while (x < matrix.getWidth()) {
                if (!matrix.get(x, y)) { x++; continue; }
                int start = x;
                while (x < matrix.getWidth() && matrix.get(x, y)) x++;
                path.append('M').append(start).append(' ').append(y).append('h').append(x - start).append("v1h-").append(x - start).append('z');
            }
        }
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + width + "\" height=\"" + height + "\" viewBox=\"0 0 "
                + matrix.getWidth() + " " + rows + "\" preserveAspectRatio=\"" + (format.square ? "xMidYMid meet" : "none")
                + "\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\" fill=\"" + hex(background) + "\"/><path fill=\""
                + hex(foreground) + "\" d=\"" + path + "\"/></svg>";
    }

    /** A {@code data:image/png;base64,...} address to put in an image's src. */
    public String dataUri() {
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(png());
    }

    /** A {@code data:image/svg+xml;base64,...} address, for browsers. */
    public String svgDataUri() {
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg().getBytes(StandardCharsets.UTF_8));
    }

    private BitMatrix encode(int w, int h) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
        if (margin >= 0) hints.put(EncodeHintType.MARGIN, margin);
        if (format == Format.QR) hints.put(EncodeHintType.ERROR_CORRECTION, switch (level) {
            case LOW -> ErrorCorrectionLevel.L;
            case MEDIUM -> ErrorCorrectionLevel.M;
            case QUARTILE -> ErrorCorrectionLevel.Q;
            case HIGH -> ErrorCorrectionLevel.H;
        });
        try {
            return new MultiFormatWriter().encode(text, format.zxing, w, h, hints);
        } catch (WriterException | IllegalArgumentException refused) {
            throw new BaobabValidationException(name() + " cannot hold \"" + shorten(text) + "\"" + hint());
        }
    }

    private String hint() {
        return switch (format) {
            case EAN_13 -> ": it needs 12 or 13 digits.";
            case EAN_8 -> ": it needs 7 or 8 digits.";
            case UPC_A -> ": it needs 11 or 12 digits.";
            case ITF -> ": it needs an even number of digits.";
            case CODE_39 -> ": it holds capital letters, digits, spaces and - . $ / + %.";
            case CODE_128 -> ": it holds plain keyboard characters, up to 80.";
            default -> ": the text is too long for it.";
        };
    }

    private String name() {
        return switch (format) {
            case QR -> "A QR code";
            case DATA_MATRIX -> "A Data Matrix code";
            case PDF_417 -> "A PDF417 code";
            default -> "A " + format.name().replace('_', '-') + " barcode";
        };
    }

    private static String shorten(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    private static int pixels(int value) {
        if (value < 16 || value > MAX_PIXELS) throw new BaobabValidationException("A barcode is 16 to " + MAX_PIXELS + " pixels a side.");
        return value;
    }

    private static int color(String hex, String what) {
        if (hex == null || !COLOR.matcher(hex.trim()).matches())
            throw new BaobabValidationException("The barcode " + what + " is a colour such as #111827.");
        return Integer.parseInt(hex.trim().replace("#", ""), 16);
    }

    private static String hex(int rgb) {
        return String.format("#%06x", rgb);
    }
}
