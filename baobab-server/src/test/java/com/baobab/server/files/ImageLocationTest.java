package com.baobab.server.files;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;

/** Where a photo was taken is removed on upload; the rest of the photo, such as which way up it is, stays. */
class ImageLocationTest {

    @Test
    void aJpegLosesItsGpsButKeepsItsOrientation() {
        byte[] photo = jpegWithGps();
        byte[] cleaned = ImageLocation.remove(photo);

        assertThat(cleaned).hasSameSizeAs(photo);
        ByteBuffer tiff = ByteBuffer.wrap(cleaned, TIFF, cleaned.length - TIFF).order(ByteOrder.BIG_ENDIAN);
        // IFD0's first entry is still Orientation = 6 (turned right).
        assertThat(tiff.getShort(TIFF + 8 + 2) & 0xffff).isEqualTo(0x0112);
        assertThat(tiff.getShort(TIFF + 8 + 2 + 8) & 0xffff).isEqualTo(6);
        // The GPS directory now has no entries, and the latitude letter is gone.
        assertThat(tiff.getShort(TIFF + GPS_IFD) & 0xffff).isZero();
        assertThat(new String(cleaned, StandardCharsets.ISO_8859_1)).doesNotContain("N\0\0\0");
    }

    @Test
    void aPngLosesItsExifChunk() {
        byte[] cleaned = ImageLocation.remove(png(true));
        assertThat(cleaned).isEqualTo(png(false));
    }

    @Test
    void anythingElseIsLeftAsItIs() {
        byte[] text = "not a photo".getBytes(StandardCharsets.UTF_8);
        assertThat(ImageLocation.remove(text)).isEqualTo(text);
    }

    private static final int TIFF = 2 + 4 + 6; // SOI, APP1 marker + length, "Exif\0\0"
    private static final int GPS_IFD = 8 + 2 + 2 * 12 + 4;

    private static byte[] jpegWithGps() {
        ByteBuffer tiff = ByteBuffer.allocate(GPS_IFD + 2 + 12 + 4).order(ByteOrder.BIG_ENDIAN);
        tiff.put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8);
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
        tiff.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(GPS_IFD);
        tiff.putInt(0);
        tiff.putShort((short) 1);
        tiff.putShort((short) 1).putShort((short) 2).putInt(2).put((byte) 'N').put((byte) 0).putShort((short) 0);
        tiff.putInt(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int length = 2 + 6 + tiff.capacity();
        out.write(0xFF); out.write(0xD8);
        out.write(0xFF); out.write(0xE1); out.write(length >> 8); out.write(length & 0xff);
        out.writeBytes("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(tiff.array());
        out.write(0xFF); out.write(0xD9);
        return out.toByteArray();
    }

    private static byte[] png(boolean withExif) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
        chunk(out, "IHDR", new byte[]{0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0});
        if (withExif) chunk(out, "eXIf", "MM\0*somewhere".getBytes(StandardCharsets.ISO_8859_1));
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        byte[] name = type.getBytes(StandardCharsets.ISO_8859_1);
        out.writeBytes(name);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
}
