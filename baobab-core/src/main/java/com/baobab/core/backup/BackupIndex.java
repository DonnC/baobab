package com.baobab.core.backup;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Every uploaded file a backup knows of, one line each, sorted by path: its size, modification time and the archive
 * that holds its bytes. A backup compares the files on disk with the previous backup's index in one pass over both,
 * so millions of files are compared without holding either list in memory; a file whose size and time match keeps
 * the older archive as its holder and is not copied again. Directories are walked one at a time, in the same order as
 * the paths sort.
 */
final class BackupIndex {

    static final String ENTRY = "files.index";

    private BackupIndex() {
    }

    /** One file: {@code path} uses {@code /}, relative to the files folder. */
    record Line(String path, long size, long modifiedMillis, String holder) {
        String encode() {
            return holder + '\t' + size + '\t' + modifiedMillis + '\t' + escape(path) + '\n';
        }

        static Line decode(String text) {
            String[] parts = text.split("\t", 4);
            if (parts.length != 4) throw new IllegalArgumentException("A damaged line in the file index");
            return new Line(unescape(parts[3]), Long.parseLong(parts[1]), Long.parseLong(parts[2]), parts[0]);
        }
    }

    /** A plain file on disk found by {@link #walk}. */
    record Found(Path file, String path, long size, long modifiedMillis) {
    }

    /** Visits every regular file under {@code root} in path order; symbolic links are not followed. */
    static void walk(Path root, Consumer<Found> visit) {
        if (!Files.isDirectory(root)) return;
        walk(root, root, visit);
    }

    private static void walk(Path root, Path folder, Consumer<Found> visit) {
        List<Object[]> children = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                BasicFileAttributes attributes = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isDirectory()) children.add(new Object[] {entry.getFileName() + "/", entry, null});
                else if (attributes.isRegularFile()) children.add(new Object[] {entry.getFileName().toString(), entry, attributes});
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        children.sort(Comparator.comparing(child -> (String) child[0]));
        for (Object[] child : children) {
            Path entry = (Path) child[1];
            if (child[2] == null) {
                walk(root, entry, visit);
            } else {
                BasicFileAttributes attributes = (BasicFileAttributes) child[2];
                String path = root.relativize(entry).toString().replace(File.separatorChar, '/');
                visit.accept(new Found(entry, path, attributes.size(), attributes.lastModifiedTime().toMillis()));
            }
        }
    }

    /** Writes index lines, gzip-compressed. */
    static final class Writer implements AutoCloseable {
        private final BufferedWriter out;

        Writer(OutputStream out) throws IOException {
            this.out = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(out, 1 << 16), StandardCharsets.UTF_8), 1 << 16);
        }

        void write(Line line) {
            try {
                out.write(line.encode());
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    /** Reads index lines in order, one at a time. */
    static final class Reader implements AutoCloseable {
        private final BufferedReader in;
        private Line next;

        Reader(InputStream in) throws IOException {
            this.in = new BufferedReader(new InputStreamReader(new GZIPInputStream(in, 1 << 16), StandardCharsets.UTF_8), 1 << 16);
            advance();
        }

        /** An empty reader, for a first backup. */
        static Reader empty() {
            return new Reader();
        }

        private Reader() {
            this.in = null;
        }

        Line peek() {
            return next;
        }

        Line take() {
            Line taken = next;
            advance();
            return taken;
        }

        private void advance() {
            if (in == null) {
                next = null;
                return;
            }
            try {
                String text = in.readLine();
                next = text == null ? null : Line.decode(text);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }

        @Override
        public void close() throws IOException {
            if (in != null) in.close();
        }
    }

    /** Some file systems keep times to the second, others to the nanosecond. */
    static boolean sameTime(long one, long other) {
        return one / 1000 == other / 1000;
    }

    private static String escape(String path) {
        return path.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char n = text.charAt(++i);
                out.append(switch (n) { case 't' -> '\t'; case 'n' -> '\n'; case 'r' -> '\r'; default -> n; });
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
