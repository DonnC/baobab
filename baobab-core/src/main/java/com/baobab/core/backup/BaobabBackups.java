package com.baobab.core.backup;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/**
 * The site's backups: what is kept, when the next one runs, and a way to make one now. Backups hold the whole
 * database, every workspace in it, so only System Managers of the main workspace may use this; trusted server code
 * may too. Each backup runs as a background job on the long queue, so Background Jobs shows its progress and result.
 *
 * <pre>{@code
 * BaobabBackups.Status status = Baobab.backups().status();
 * String job = Baobab.backups().backUpNow();          // the background job's name
 * }</pre>
 */
public interface BaobabBackups {

    /** Settings, the stored backups (newest first) and the latest runs. */
    Status status();

    /** Queues a backup now, whatever the schedule; returns the background job's name. */
    String backUpNow();

    record Status(boolean enabled, boolean serverAllows, String destination, LocalTime at, ZoneId zone, boolean files,
                  int keepDays, int keepAtLeast, boolean encrypted, Instant nextRun, List<Stored> backups, List<Run> runs) {
    }

    /** One backup kept at the destination. */
    record Stored(String name, Instant createdAt, long bytes, String database, boolean files, boolean filesFull,
                  long filesInArchive, boolean encrypted, List<String> needs, String trigger) {
    }

    /** One run: {@code status} is Running, Done or Failed. */
    record Run(String job, Instant startedAt, Instant finishedAt, String status, String archive, long bytes,
               String message, String trigger) {
    }
}
