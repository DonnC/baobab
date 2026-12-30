package com.baobab.core.backup;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The tar format a backup archive uses: POSIX ustar, with a PAX header for names longer than ustar allows, sizes
 * over 8 GB and exact modification times. Standard {@code tar} reads it. Only regular files are written; a reader
 * sees regular files and skips anything else.
 */
public final class BackupTar {

    private static final int BLOCK = 512;
    private static final byte[] ZEROS = new byte[BLOCK];

    private BackupTar() {
    }

    /** Writes entries one after another; each entry's bytes are written to the stream {@link #entry} returns. */
    public static final class Writer implements AutoCloseable {
        private final OutputStream out;
        private long open = -1;
        private long written;

        public Writer(OutputStream out) {
            this.out = out;
        }

        /** Starts an entry of exactly {@code size} bytes; write them, then close the returned stream. */
        public OutputStream entry(String name, long size, long modifiedMillis) throws IOException {
            if (open >= 0) throw new IllegalStateException("The previous entry is still open");
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            boolean pax = nameBytes.length > 100 || size > 077777777777L || !isAscii(nameBytes);
            if (pax) {
                Map<String, String> records = new LinkedHashMap<>();
                records.put("path", name);
                records.put("size", Long.toString(size));
                records.put("mtime", (modifiedMillis / 1000) + "." + String.format("%03d", Math.floorMod(modifiedMillis, 1000)));
                byte[] body = paxBody(records);
                out.write(header("PaxHeaders/" + Math.abs(name.hashCode()), body.length, modifiedMillis, (byte) 'x'));
                out.write(body);
                pad(body.length);
            }
            out.write(header(pax ? shortName(name) : name, pax ? Math.min(size, 077777777777L) : size, modifiedMillis, (byte) '0'));
            open = size;
            written = 0;
            return new OutputStream() {
                @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    if (written + length > open) throw new IOException(name + " is longer than its declared " + open + " bytes");
                    out.write(bytes, offset, length);
                    written += length;
                }

                @Override public void close() throws IOException {
                    if (open < 0) return;
                    if (written != open) throw new IOException(name + " has " + written + " of its " + open + " bytes");
                    pad(open);
                    open = -1;
                }
            };
        }

        @Override
        public void close() throws IOException {
            out.write(ZEROS);
            out.write(ZEROS);
            out.close();
        }

        private void pad(long length) throws IOException {
            int rest = (int) (length % BLOCK);
            if (rest != 0) out.write(ZEROS, 0, BLOCK - rest);
        }
    }

    /** One entry read from an archive; read its bytes from {@link #stream} before asking for the next. */
    public record Entry(String name, long size, long modifiedMillis, InputStream stream) {
    }

    /** Reads entries in order. */
    public static final class Reader implements AutoCloseable {
        private final InputStream in;
        private long left;
        private long padding;

        public Reader(InputStream in) {
            this.in = in;
        }

        /** The next regular file, or null at the end. */
        public Entry next() throws IOException {
            skip(left + padding);
            left = 0;
            padding = 0;
            Map<String, String> pax = Map.of();
            while (true) {
                byte[] header = in.readNBytes(BLOCK);
                if (header.length == 0) return null;
                if (header.length < BLOCK) throw new EOFException("The archive is cut off.");
                if (Arrays.equals(header, ZEROS)) return null;
                if (!checksumMatches(header)) throw new IOException("The archive is damaged: a header does not match its checksum.");
                byte type = header[156];
                long size = octal(header, 124, 12);
                if (type == 'x') {
                    pax = parsePax(readFully(size));
                    skip(padding(size));
                    continue;
                }
                String name = pax.containsKey("path") ? pax.get("path") : name(header);
                if (pax.containsKey("size")) size = Long.parseLong(pax.get("size"));
                long modified = pax.containsKey("mtime") ? (long) (Double.parseDouble(pax.get("mtime")) * 1000) : octal(header, 136, 12) * 1000;
                pax = Map.of();
                if (type != '0' && type != 0) {
                    skip(size + padding(size));
                    continue;
                }
                left = size;
                padding = padding(size);
                InputStream body = new FilterInputStream(in) {
                    @Override public int read() throws IOException {
                        if (left <= 0) return -1;
                        int b = super.read();
                        if (b >= 0) left--;
                        return b;
                    }

                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        if (left <= 0) return -1;
                        int n = super.read(bytes, offset, (int) Math.min(length, left));
                        if (n < 0) throw new EOFException("The archive is cut off inside " + name + ".");
                        left -= n;
                        return n;
                    }

                    @Override public void close() {
                        // The archive stays open for the next entry.
                    }
                };
                return new Entry(name, size, modified, body);
            }
        }

        @Override
        public void close() throws IOException {
            in.close();
        }

        private byte[] readFully(long size) throws IOException {
            if (size > 1 << 20) throw new IOException("The archive is damaged: a header is too long.");
            byte[] bytes = in.readNBytes((int) size);
            if (bytes.length != size) throw new EOFException("The archive is cut off.");
            return bytes;
        }

        private void skip(long count) throws IOException {
            while (count > 0) {
                long skipped = in.skip(count);
                if (skipped <= 0) {
                    if (in.read() < 0) throw new EOFException("The archive is cut off.");
                    skipped = 1;
                }
                count -= skipped;
            }
        }
    }

    private static long padding(long size) {
        int rest = (int) (size % BLOCK);
        return rest == 0 ? 0 : BLOCK - rest;
    }

    private static byte[] header(String name, long size, long modifiedMillis, byte type) {
        byte[] header = new byte[BLOCK];
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(nameBytes, 0, header, 0, Math.min(100, nameBytes.length));
        octal(header, 100, 8, 0600);
        octal(header, 108, 8, 0);
        octal(header, 116, 8, 0);
        octal(header, 124, 12, size);
        octal(header, 136, 12, Math.max(0, modifiedMillis / 1000));
        Arrays.fill(header, 148, 156, (byte) ' ');
        header[156] = type;
        System.arraycopy("ustar\u000000".getBytes(StandardCharsets.US_ASCII), 0, header, 257, 8);
        long sum = 0;
        for (byte b : header) sum += b & 0xff;
        octal(header, 148, 7, sum);
        header[155] = ' ';
        return header;
    }

    private static void octal(byte[] header, int offset, int length, long value) {
        String digits = Long.toOctalString(value);
        int width = length - 1;
        if (digits.length() > width) throw new IllegalArgumentException("Too large for the tar header: " + value);
        String padded = "0".repeat(width - digits.length()) + digits;
        System.arraycopy(padded.getBytes(StandardCharsets.US_ASCII), 0, header, offset, width);
        header[offset + width] = 0;
    }

    private static long octal(byte[] header, int offset, int length) {
        long value = 0;
        for (int i = offset; i < offset + length; i++) {
            byte b = header[i];
            if (b == 0 || b == ' ') {
                if (value == 0 && i < offset + length - 1) continue;
                break;
            }
            if (b < '0' || b > '7') break;
            value = value * 8 + (b - '0');
        }
        return value;
    }

    private static boolean checksumMatches(byte[] header) {
        long sum = 0;
        for (int i = 0; i < BLOCK; i++) sum += (i >= 148 && i < 156) ? ' ' : header[i] & 0xff;
        return sum == octal(header, 148, 8);
    }

    private static String name(byte[] header) {
        String name = text(header, 0, 100);
        String prefix = text(header, 345, 155);
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static String text(byte[] header, int offset, int length) {
        int end = offset;
        while (end < offset + length && header[end] != 0) end++;
        return new String(header, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static String shortName(String name) {
        byte[] bytes = name.replaceAll("[^ -~]", "_").getBytes(StandardCharsets.US_ASCII);
        return new String(bytes, Math.max(0, bytes.length - 100), Math.min(100, bytes.length), StandardCharsets.US_ASCII);
    }

    private static boolean isAscii(byte[] bytes) {
        for (byte b : bytes) if (b < 0) return false;
        return true;
    }

    private static byte[] paxBody(Map<String, String> records) {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> record : records.entrySet()) {
            String content = " " + record.getKey() + "=" + record.getValue() + "\n";
            int contentLength = content.getBytes(StandardCharsets.UTF_8).length;
            int length = contentLength + 1;
            while (Integer.toString(length).length() + contentLength != length) length = Integer.toString(length).length() + contentLength;
            body.append(length).append(content);
        }
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, String> parsePax(byte[] body) {
        Map<String, String> records = new LinkedHashMap<>();
        int at = 0;
        while (at < body.length) {
            int space = at;
            while (space < body.length && body[space] != ' ') space++;
            int length = Integer.parseInt(new String(body, at, space - at, StandardCharsets.US_ASCII));
            String record = new String(body, space + 1, length - (space - at) - 2, StandardCharsets.UTF_8);
            int equals = record.indexOf('=');
            if (equals > 0) records.put(record.substring(0, equals), record.substring(equals + 1));
            at += length;
        }
        return records;
    }
}
