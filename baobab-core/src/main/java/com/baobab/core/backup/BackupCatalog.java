package com.baobab.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The backups a destination holds, from the small manifest stored beside each archive, and which of them can go.
 * Retention keeps every backup younger than the days chosen and always the newest few; a backup that a kept one still
 * needs files from is kept too, so deleting never breaks a restore.
 */
public final class BackupCatalog {

    private static final int MOST_LISTED = 2_000;

    private BackupCatalog() {
    }

    /** Every complete backup there, oldest first: an archive with its manifest beside it. */
    public static List<BackupManifest> read(BaobabBackupDestination destination) throws IOException {
        List<BaobabBackupDestination.Stored> stored = destination.list();
        Set<String> archives = new HashSet<>();
        for (BaobabBackupDestination.Stored file : stored) if (file.file().endsWith(BackupManifest.ARCHIVE)) archives.add(file.file());
        List<BackupManifest> manifests = new ArrayList<>();
        for (BaobabBackupDestination.Stored file : stored.stream().filter(f -> f.file().endsWith(BackupManifest.SIDECAR))
                .sorted(Comparator.comparing(BaobabBackupDestination.Stored::file).reversed()).limit(MOST_LISTED).toList()) {
            try (InputStream in = destination.open(file.file())) {
                BackupManifest manifest = BackupManifest.parse(new String(in.readNBytes(1 << 20), StandardCharsets.UTF_8), file.file());
                if (archives.contains(manifest.archive())) manifests.add(manifest);
            } catch (IOException | RuntimeException unreadable) {
                // Not a backup manifest, or one being written: skipped.
            }
        }
        manifests.sort(Comparator.comparing(BackupManifest::createdAt));
        return manifests;
    }

    /** The backups retention removes now: older than {@code keepDays}, beyond the newest {@code keepAtLeast}, needed by none kept. */
    public static List<BackupManifest> expired(List<BackupManifest> backups, int keepDays, int keepAtLeast, Instant now) {
        List<BackupManifest> newestFirst = backups.stream().sorted(Comparator.comparing(BackupManifest::createdAt).reversed()).toList();
        Instant cutoff = now.minus(Duration.ofDays(Math.max(1, keepDays)));
        Set<String> kept = new LinkedHashSet<>();
        for (int i = 0; i < newestFirst.size(); i++) {
            BackupManifest backup = newestFirst.get(i);
            if (i < Math.max(1, keepAtLeast) || !backup.createdAt().isBefore(cutoff)) kept.add(backup.name());
        }
        return removable(newestFirst, kept);
    }

    /**
     * The oldest backups to remove to free {@code needed} bytes when space is short, never the newest
     * {@code keepAtLeast} nor one those need. Oldest first.
     */
    public static List<BackupManifest> toFree(List<BackupManifest> backups, long needed, int keepAtLeast) {
        List<BackupManifest> newestFirst = backups.stream().sorted(Comparator.comparing(BackupManifest::createdAt).reversed()).toList();
        Set<String> kept = new LinkedHashSet<>();
        for (int i = 0; i < Math.min(newestFirst.size(), Math.max(1, keepAtLeast)); i++) kept.add(newestFirst.get(i).name());
        List<BackupManifest> candidates = removable(newestFirst, kept);
        List<BackupManifest> chosen = new ArrayList<>();
        long freed = 0;
        for (BackupManifest candidate : candidates) {
            if (freed >= needed) break;
            chosen.add(candidate);
            freed += candidate.archiveBytes();
        }
        return chosen;
    }

    /** Everything not kept and not needed by a kept backup, oldest first. */
    private static List<BackupManifest> removable(List<BackupManifest> newestFirst, Set<String> kept) {
        Set<String> needed = new HashSet<>(kept);
        for (BackupManifest backup : newestFirst) if (kept.contains(backup.name())) needed.addAll(backup.needs());
        List<BackupManifest> removable = new ArrayList<>(newestFirst.stream().filter(backup -> !needed.contains(backup.name())).toList());
        removable.sort(Comparator.comparing(BackupManifest::createdAt));
        return removable;
    }

    /** Removes a backup's archive and the manifest beside it. */
    public static void delete(BaobabBackupDestination destination, BackupManifest backup) throws IOException {
        // The archive first: a manifest left without its archive is not listed.
        destination.delete(backup.archive());
        destination.delete(backup.name() + BackupManifest.SIDECAR);
    }
}
