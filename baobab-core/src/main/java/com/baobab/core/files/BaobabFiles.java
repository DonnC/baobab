package com.baobab.core.files;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Stores files that app code makes, such as a statement from a background job, in the same file store, with the same
 * checks and the same File record as an upload. Use {@code Baobab.files()}.
 *
 * <pre>{@code
 * // A statement in a folder, private to the person (or job) that made it; the folder needs no setting up.
 * BaobabFiles.Stored statement = Baobab.files().store("statement-2026-12.pdf", pdfPath,
 *         BaobabFiles.Options.in("statements/2026-12"));
 *
 * // Attached to a customer, so it shows on the customer's form for whoever may read the customer.
 * Baobab.files().store("contract.pdf", stream, BaobabFiles.Options.in("contracts").attachTo("Customer", customer.getName()));
 *
 * // Give one person the file as well.
 * Baobab.sharing().share(Baobab.get("File", statement.id()).orElseThrow(), RecordGrant.user("ann@example.org"));
 * }</pre>
 *
 * Content is streamed to the store, never held in memory whole; an {@link InputStream} is copied to a temporary file
 * first. Files are private unless {@link Options#publicFile()} is chosen. Report exports use their own folder,
 * {@code exports}, which the report cleanup empties; keep app files out of it.
 */
public interface BaobabFiles {

    /** A stored file: its File record id, name, folder, size in bytes, content type and the address to open it. */
    record Stored(String id, String name, @Nullable String folder, long size, String contentType, String url) {
    }

    /**
     * Where and how a file is kept. A folder uses letters, digits, spaces, {@code _ - . /}, with parts of up to 64
     * characters; it is made when first used.
     */
    record Options(@Nullable String folder, boolean privateFile, @Nullable String attachToType,
                   @Nullable String attachToName, @Nullable String contentType, boolean replace) {

        public Options(@Nullable String folder, boolean privateFile, @Nullable String attachToType,
                       @Nullable String attachToName, @Nullable String contentType) {
            this(folder, privateFile, attachToType, attachToName, contentType, false);
        }

        /** Private, in no folder, attached to nothing. */
        public static Options none() {
            return new Options(null, true, null, null, null);
        }

        /** Private, in {@code folder}. */
        public static Options in(String folder) {
            return new Options(folder, true, null, null, null);
        }

        /** Attached to one record, which the caller must be allowed to change (within their record scope, or by an Edit share). */
        public Options attachTo(String documentType, String name) {
            return new Options(folder, privateFile, documentType, name, contentType, replace);
        }

        /** Anyone with the address may open it, as with a public upload; needs File's publish right, as uploads do. */
        public Options publicFile() {
            return new Options(folder, false, attachToType, attachToName, contentType, replace);
        }

        /** The content type, when the file name's extension does not say it (otherwise worked out from the name). */
        public Options contentType(String type) {
            return new Options(folder, privateFile, attachToType, attachToName, type, replace);
        }

        /**
         * Replaces the file of the same name attached to the same record in the same folder, such as a brief printed
         * again: the new file is stored, then the older ones are deleted with their content. Needs {@link #attachTo}.
         */
        public Options replacing() {
            return new Options(folder, privateFile, attachToType, attachToName, contentType, true);
        }
    }


    /** Stores the file at {@code content} under {@code fileName}. */
    Stored store(String fileName, Path content, Options options);

    /** Stores what {@code content} holds under {@code fileName}; the stream is read to its end but not closed. */
    Stored store(String fileName, InputStream content, Options options);

    /** {@link #store(String, Path, Options)} with {@link Options#none()}. */
    default Stored store(String fileName, Path content) {
        return store(fileName, content, Options.none());
    }

    /**
     * One file in a folder, as a file browser shows it. The storage path and the store that holds it stay on the server.
     */
    record Entry(String id, String name, String fileName, @Nullable String contentType, long size, boolean privateFile,
                 @Nullable String owner, java.time.@Nullable Instant modifiedAt, @Nullable String url,
                 @Nullable String attachedToType, @Nullable String attachedToId) {
    }

    /**
     * What to show of a folder: files whose name contains {@code search} (all when empty), newest first or by name, one
     * page of {@code size} (up to 200).
     */
    record Browse(@Nullable String search, boolean byName, int page, int size) {
        /** The first 50 files, newest first. */
        public static Browse first() {
            return new Browse(null, false, 1, 50);
        }

        public Browse search(String text) {
            return new Browse(text, byName, page, size);
        }

        public Browse sortedByName() {
            return new Browse(search, true, page, size);
        }

        public Browse page(int number) {
            return new Browse(search, byName, number, size);
        }
    }

    /**
     * A folder: its path ({@code ""} for the top), the names of the folders directly in it, and one page of its files,
     * with how many there are in all. {@code moreFolders} is true when it holds more folders than the
     * {@value #FOLDER_SCAN} paths a read looks at; the names shown are then a part of them.
     */
    record Folder(String path, List<String> folders, boolean moreFolders, List<Entry> files, long total, int page, int size) {
    }

    /** How many distinct folder paths one read of a folder looks at. */
    int FOLDER_SCAN = 2000;

    /**
     * A folder as the caller may see it: only files they can read count, for its subfolders and its files. A folder is a
     * path such as {@code "reports/2026"}; leading and trailing slashes are ignored, and {@code ""} or null is the top.
     *
     * <pre>{@code
     * BaobabFiles.Folder briefs = Baobab.files().folder("project-briefs", BaobabFiles.Browse.first());
     * briefs.folders();   // ["2026", ...]
     * briefs.files();     // the newest 50 briefs; briefs.total() says how many there are
     * }</pre>
     */
    Folder folder(@Nullable String path, Browse browse);

    /** A folder path as stored: slashes trimmed, repeated ones joined; {@code ""} for the top. */
    static String folderPath(@Nullable String path) {
        if (path == null) return "";
        String normal = path.replace('\\', '/').trim().replaceAll("/+", "/");
        return normal.replaceAll("^/+", "").replaceAll("/+$", "");
    }
}
