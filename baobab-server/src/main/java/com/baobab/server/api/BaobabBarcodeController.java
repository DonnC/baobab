package com.baobab.server.api;

import com.baobab.core.barcode.BaobabBarcode;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/**
 * Draws a QR code or barcode for anyone signed in, for portals, web pages and scripts:
 * {@code GET /api/barcode?text=INV-1&format=code_128&type=svg}. Nothing is stored or looked up; the text is drawn as given.
 */
@RestController
@RequestMapping("/api/barcode")
public class BaobabBarcodeController {

    @GetMapping
    public ResponseEntity<byte[]> draw(@RequestParam String text,
                                       @RequestParam(defaultValue = "qr") String format,
                                       @RequestParam(defaultValue = "png") String type,
                                       @RequestParam(required = false) Integer size,
                                       @RequestParam(required = false) Integer width,
                                       @RequestParam(required = false) Integer height,
                                       @RequestParam(required = false) Integer margin,
                                       @RequestParam(required = false) String color,
                                       @RequestParam(required = false) String background,
                                       @RequestParam(required = false) String level) {
        BaobabBarcode code = BaobabBarcode.of(BaobabBarcode.Format.parse(format), text);
        if (size != null) code.size(size);
        if (width != null) code.width(width);
        if (height != null) code.height(height);
        if (margin != null) code.margin(margin);
        if (color != null && !color.isBlank()) code.color(color);
        if (background != null && !background.isBlank()) code.background(background);
        if (level != null && !level.isBlank()) code.level(level(level));
        boolean svg = "svg".equalsIgnoreCase(type);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(svg ? MediaType.parseMediaType("image/svg+xml") : MediaType.IMAGE_PNG)
                .body(svg ? code.svg().getBytes(StandardCharsets.UTF_8) : code.png());
    }

    static BaobabBarcode.Level level(String value) {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "L", "LOW" -> BaobabBarcode.Level.LOW;
            case "Q", "QUARTILE" -> BaobabBarcode.Level.QUARTILE;
            case "H", "HIGH" -> BaobabBarcode.Level.HIGH;
            default -> BaobabBarcode.Level.MEDIUM;
        };
    }
}
