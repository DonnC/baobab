package com.baobab.core.files;

import java.io.InputStream;
import java.nio.file.Path;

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
                   @Nullable String attachToName, @Nullable String contentType) {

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
            return new Options(folder, privateFile, documentType, name, contentType);
        }

        /** Anyone with the address may open it, as with a public upload; needs File's publish right, as uploads do. */
        public Options publicFile() {
            return new Options(folder, false, attachToType, attachToName, contentType);
        }

        /** The content type, when the file name's extension does not say it (otherwise worked out from the name). */
        public Options contentType(String type) {
            return new Options(folder, privateFile, attachToType, attachToName, type);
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
}
