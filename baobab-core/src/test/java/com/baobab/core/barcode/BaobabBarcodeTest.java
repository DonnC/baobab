package com.baobab.core.barcode;

import com.baobab.core.exception.BaobabValidationException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabBarcodeTest {

    @Test
    void aQrCodeIsAPngOfTheRequestedSizeInTheChosenColours() throws Exception {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(
                BaobabBarcode.qr("https://example.com/verify/INV-1").size(240).color("#1f2937").png()));
        assertThat(image.getWidth()).isEqualTo(240);
        assertThat(image.getHeight()).isEqualTo(240);
        assertThat(image.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0xFFFFFF);
        boolean dark = false;
        for (int x = 0; x < 240 && !dark; x++) dark = (image.getRGB(x, 120) & 0xFFFFFF) == 0x1f2937;
        assertThat(dark).isTrue();
    }

    @Test
    void barsAreDrawnAsAStretchedSvgAndADataAddress() {
        String svg = BaobabBarcode.of(BaobabBarcode.Format.CODE_128, "INV-000123").width(300).height(60).svg();
        assertThat(svg).startsWith("<svg").contains("width=\"300\"").contains("height=\"60\"").contains("preserveAspectRatio=\"none\"")
                .contains("<path");
        assertThat(BaobabBarcode.of(BaobabBarcode.Format.EAN_13, "590123412345").dataUri()).startsWith("data:image/png;base64,");
        assertThat(BaobabBarcode.qr("x").svgDataUri()).startsWith("data:image/svg+xml;base64,");
    }

    @Test
    void formatsAreReadFromFriendlyNames() {
        assertThat(BaobabBarcode.Format.parse("qr")).isEqualTo(BaobabBarcode.Format.QR);
        assertThat(BaobabBarcode.Format.parse("code128")).isEqualTo(BaobabBarcode.Format.CODE_128);
        assertThat(BaobabBarcode.Format.parse("ean-13")).isEqualTo(BaobabBarcode.Format.EAN_13);
        assertThatThrownBy(() -> BaobabBarcode.Format.parse("aztec")).isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("not known");
    }

    @Test
    void textAFormatCannotHoldAndOversizedRequestsAreRefusedWithAReason() {
        assertThatThrownBy(() -> BaobabBarcode.of(BaobabBarcode.Format.EAN_13, "ABC").png())
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("12 or 13 digits");
        assertThatThrownBy(() -> BaobabBarcode.qr("x").size(5000)).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> BaobabBarcode.qr("x".repeat(BaobabBarcode.MAX_TEXT + 1))).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> BaobabBarcode.qr("x").color("red")).isInstanceOf(BaobabValidationException.class);
    }
}
