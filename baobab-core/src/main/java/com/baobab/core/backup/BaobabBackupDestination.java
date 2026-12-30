package com.baobab.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.util.List;

/**
 * Where backups are kept. Baobab ships {@code folder}, a folder on the server or a network share mounted there; an app
 * adds another, such as an S3 or MinIO bucket, by making a Spring bean of this type and naming it in
 * {@code baobab.backup.destination}. A backup is written as one stream, so nothing needs to fit in memory or on the
 * server's disk twice, and is only listed once {@link Upload#commit} has run.
 */
public interface BaobabBackupDestination {

    /** The name {@code baobab.backup.destination} uses, such as {@code "folder"}. */
    String name();

    /** Where it is, for messages and Desk, such as {@code /mnt/backups}; never a password or key. */
    String describe();

    /** Starts writing {@code file}; it appears in {@link #list} only after {@link Upload#commit}. */
    Upload begin(String file) throws IOException;

    /** Reads a stored file from its start. */
    InputStream open(String file) throws IOException;

    /** The stored files, in any order. */
    List<Stored> list() throws IOException;

    void delete(String file) throws IOException;

    /** Bytes still free there, or -1 when it cannot tell (most cloud storage). */
    default long usableSpace() {
        return -1;
    }

    /** One file being written. */
    interface Upload extends AutoCloseable {
        OutputStream stream();

        /** Makes the file final and visible. */
        void commit() throws IOException;

        /** Called when it was not committed: removes what was written. */
        @Override
        void close() throws IOException;
    }

    record Stored(String file, long bytes, Instant modified) {
    }
}
