package com.baobab.core.servers;

import com.baobab.core.cache.CacheUse;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One running Baobab server, as it last reported itself to the others.
 *
 * @param id               this run's id; a restart gets a new one
 * @param host             the machine's name
 * @param port             the port it serves on
 * @param version          the Baobab version it runs, or {@code "unknown"} when not built as a release
 * @param startedAt        when it started
 * @param lastSeen         when it last reported; servers that stop reporting leave the list within about a minute
 * @param runsJobs         whether it runs background jobs and schedules ({@code baobab.scheduling.enabled})
 * @param siteKey          the id of the site key it encrypts with: a short fingerprint, never the key; null if none yet
 * @param filesShared      whether its uploaded files are kept in a folder this check can see ({@code true} for the
 *                         folder store); {@code false} for other stores, which are shared by nature
 * @param cannotSeeFilesOf the servers whose files folder it cannot see: not the same shared folder
 * @param caches           how each shared cache has been used on it since it started
 */
public record BaobabServer(String id, String host, int port, String version, Instant startedAt, Instant lastSeen,
                           boolean runsJobs, @Nullable String siteKey, boolean filesShared, List<String> cannotSeeFilesOf,
                           List<CacheUse> caches) {
    public BaobabServer {
        cannotSeeFilesOf = cannotSeeFilesOf == null ? List.of() : List.copyOf(cannotSeeFilesOf);
        caches = caches == null ? List.of() : List.copyOf(caches);
    }
}
