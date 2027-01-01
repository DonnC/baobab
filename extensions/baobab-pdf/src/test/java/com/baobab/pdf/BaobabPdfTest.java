package com.baobab.pdf;

import com.baobab.core.print.BaobabPdfOptions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabPdfTest {

    private static final String DOT = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

    @Test
    void makesAPdfWithImagesFromTheDocumentAndFetchesNothingOutside() throws Exception {
        try (ServerSocket outside = new ServerSocket(0)) {
            outside.setSoTimeout(300);
            String html = "<html><head><style>@page { size: A4 portrait; margin: 15mm; }</style></head><body>"
                    + "<h1>Invoice INV-0042 — Café ü</h1><img src=\"" + DOT + "\"/>"
                    + "<img src=\"http://127.0.0.1:" + outside.getLocalPort() + "/secret.png\"/>"
                    + "<link rel=\"stylesheet\" href=\"http://127.0.0.1:" + outside.getLocalPort() + "/x.css\"/>"
                    + "<table><tr><td>Hours</td><td>7.5</td></tr></table></body></html>";
            ByteArrayOutputStream pdf = new ByteArrayOutputStream();
            new BaobabPdf("").render(html, pdf);
            assertThat(new String(pdf.toByteArray(), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
            boolean asked;
            try (var ignored = outside.accept()) {
                asked = true;
            } catch (SocketTimeoutException none) {
                asked = false;
            }
            assertThat(asked).as("the renderer must not fetch outside addresses").isFalse();
        }
    }

    @Test
    void appsCanAskForATaggedPdfAndUseTheBuilderDirectly() throws Exception {
        String html = "<html lang=\"en\"><head><title>Ticket</title></head><body><h1>Ticket 7</h1><img src=\"" + DOT + "\" alt=\"dot\"/></body></html>";
        byte[] tagged = new BaobabPdf("").render(html);
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        new BaobabPdf("").render(html, BaobabPdfOptions.DEFAULT.accessibleToo(), plain);
        assertThat(new String(plain.toByteArray(), StandardCharsets.ISO_8859_1)).contains("StructTreeRoot");
        assertThat(new String(tagged, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

        ByteArrayOutputStream direct = new ByteArrayOutputStream();
        var builder = new BaobabPdf("").builder();
        builder.withW3cDocument(BaobabPdf.parse(html), null);
        builder.toStream(direct);
        builder.run();
        assertThat(direct.size()).isPositive();
    }
}
