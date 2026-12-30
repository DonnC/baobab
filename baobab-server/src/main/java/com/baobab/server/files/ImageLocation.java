package com.baobab.server.files;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Removes where a photo was taken from JPEG and PNG files: the GPS block of the EXIF data is emptied and XMP blocks
 * (which may repeat it) are dropped. Everything else stays, including the orientation, so phone photos keep their
 * way up. Any other file, or a file it cannot read, is returned unchanged.
 */
final class ImageLocation {
    private static final byte[] EXIF = "Exif\0\0".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] XMP = "http://ns.adobe.com/xap/1.0/".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    private static final int GPS_TAG = 0x8825;

    private ImageLocation() {
    }

    static byte[] remove(byte[] content) {
        try {
            if (content.length > 4 && (content[0] & 0xff) == 0xff && (content[1] & 0xff) == 0xd8) return jpeg(content);
            if (content.length > 8 && Arrays.equals(Arrays.copyOf(content, 8), PNG)) return png(content);
        } catch (RuntimeException unreadable) {
            // A damaged or unusual file: keep it as it came rather than refuse it.
        }
        return content;
    }

    private static byte[] jpeg(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 2);
        int at = 2;
        while (at + 4 <= in.length) {
            if ((in[at] & 0xff) != 0xff) return in;
            int marker = in[at + 1] & 0xff;
            if (marker == 0xda) { // Start of scan: the picture itself follows; copy the rest as it is.
                out.write(in, at, in.length - at);
                return out.toByteArray();
            }
            int length = ((in[at + 2] & 0xff) << 8) | (in[at + 3] & 0xff);
            if (length < 2 || at + 2 + length > in.length) return in;
            byte[] segment = Arrays.copyOfRange(in, at, at + 2 + length);
            if (marker == 0xe1 && starts(segment, 4, XMP)) {
                at += 2 + length;
                continue; // XMP may hold the location too; nothing in it is needed to show the photo.
            }
            if (marker == 0xe1 && starts(segment, 4, EXIF)) emptyGps(segment, 4 + EXIF.length);
            out.write(segment, 0, segment.length);
            at += 2 + length;
        }
        out.write(in, at, in.length - at); // Whatever is left, such as the end marker, stays as it is.
        return out.toByteArray();
    }

    /** Empties the GPS block of a TIFF structure starting at {@code tiff}: its entries go, the block stays valid. */
    private static void emptyGps(byte[] data, int tiff) {
        ByteBuffer buffer = ByteBuffer.wrap(data);
        buffer.order(data[tiff] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        int first = tiff + buffer.getInt(tiff + 4);
        int entries = Short.toUnsignedInt(buffer.getShort(first));
        for (int i = 0; i < entries; i++) {
            int entry = first + 2 + i * 12;
            if (Short.toUnsignedInt(buffer.getShort(entry)) != GPS_TAG) continue;
            int gps = tiff + buffer.getInt(entry + 8);
            int count = Short.toUnsignedInt(buffer.getShort(gps));
            int end = Math.min(data.length, gps + 2 + count * 12 + 4);
            // Values longer than four bytes sit elsewhere; empty those first, then the entries themselves.
            for (int g = 0; g < count; g++) {
                int item = gps + 2 + g * 12;
                int size = typeSize(Short.toUnsignedInt(buffer.getShort(item + 2))) * buffer.getInt(item + 4);
                if (size > 4) {
                    int offset = tiff + buffer.getInt(item + 8);
                    if (offset > 0 && offset + size <= data.length) Arrays.fill(data, offset, offset + size, (byte) 0);
                }
            }
            Arrays.fill(data, gps + 2, Math.max(gps + 2, end - 4), (byte) 0);
            buffer.putShort(gps, (short) 0);
            return;
        }
    }

    private static int typeSize(int type) {
        return switch (type) {
            case 3, 8 -> 2;
            case 4, 9, 11 -> 4;
            case 5, 10, 12 -> 8;
            default -> 1;
        };
    }

    private static byte[] png(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 8);
        int at = 8;
        while (at + 12 <= in.length) {
            int length = ByteBuffer.wrap(in, at, 4).getInt();
            if (length < 0 || at + 12 + length > in.length) return in;
            String type = new String(in, at + 4, 4, StandardCharsets.ISO_8859_1);
            boolean location = type.equals("eXIf") || (type.equals("iTXt") && starts(in, at + 8, "XML:com.adobe.xmp".getBytes(StandardCharsets.ISO_8859_1)));
            if (!location) out.write(in, at, 12 + length);
            at += 12 + length;
            if (type.equals("IEND")) return out.toByteArray();
        }
        return in;
    }

    private static boolean starts(byte[] data, int at, byte[] prefix) {
        if (at + prefix.length > data.length) return false;
        for (int i = 0; i < prefix.length; i++) if (data[at + i] != prefix[i]) return false;
        return true;
    }
}
