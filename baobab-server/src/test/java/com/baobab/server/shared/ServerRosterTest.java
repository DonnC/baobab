package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.servers.BaobabServer;
import com.baobab.core.shared.MemorySharedStore;
import java.nio.file.Path;
import java.time.Clock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Two or three servers sharing one store, as they share Redis. */
class ServerRosterTest {
    private final MemorySharedStore store = new MemorySharedStore(1_000);

    private ServerRoster server(int port, @Nullable String key, @Nullable Path files, boolean jobs, String version) {
        return new ServerRoster(store, () -> key, files, jobs, version, "host" + port, port, Clock.systemUTC(), () -> { });
    }

    @Test
    void serversSeeEachOtherAndAgreeWhenSetUpTheSame(@TempDir Path shared) {
        ServerRoster one = server(1, "key-a", shared, true, "0.4.0");
        ServerRoster two = server(2, "key-a", shared, false, "0.4.0");
        one.start();
        two.start();
        one.beat();
        assertThat(one.list()).extracting(BaobabServer::port).containsExactly(1, 2);
        assertThat(two.list()).extracting(BaobabServer::port).containsExactly(2, 1);
        assertThat(one.problems()).isEmpty();
        assertThat(two.thisServer().runsJobs()).isFalse();
    }

    @Test
    void aServerWithAnotherSiteKeyRefusesToStart(@TempDir Path shared) {
        server(1, "key-a", shared, true, "0.4.0").start();
        assertThatThrownBy(() -> server(2, "key-b", shared, true, "0.4.0").start())
                .isInstanceOf(BaobabConfigurationException.class)
                .hasMessageContaining("key-b").hasMessageContaining("host1:1").hasMessageContaining("BAOBAB_SECRET_KEY");
    }

    @Test
    void separateFilesFoldersAreFoundBeforeUploadsGoMissing(@TempDir Path folderOne, @TempDir Path folderTwo) {
        ServerRoster one = server(1, "key-a", folderOne, true, "0.4.0");
        ServerRoster two = server(2, "key-a", folderTwo, true, "0.4.0");
        one.start();
        two.start();
        one.beat();
        assertThat(two.thisServer().cannotSeeFilesOf()).containsExactly("host1:1");
        assertThat(one.thisServer().cannotSeeFilesOf()).containsExactly("host2:2");
        assertThat(one.problems()).anyMatch(problem -> problem.startsWith("host1:1 cannot see the files folder of host2:2"));
    }

    @Test
    void otherFileStoresAreNotChecked(@TempDir Path folderOne) {
        ServerRoster one = server(1, "key-a", folderOne, true, "0.4.0");
        ServerRoster bucket = server(2, "key-a", null, true, "0.4.0");
        one.start();
        bucket.start();
        one.beat();
        assertThat(one.problems()).isEmpty();
    }

    @Test
    void noServerRunningJobsAndMixedVersionsAreSaid() {
        ServerRoster one = server(1, null, null, false, "0.3.0");
        ServerRoster two = server(2, null, null, false, "0.4.0");
        one.start();
        two.start();
        assertThat(two.problems()).hasSize(2)
                .anyMatch(problem -> problem.startsWith("No server runs background jobs"))
                .anyMatch(problem -> problem.contains("0.3.0 on host1:1; 0.4.0 on host2:2"));
    }

    @Test
    void aStoppedServerLeavesTheList(@TempDir Path shared) {
        ServerRoster one = server(1, "key-a", shared, true, "0.4.0");
        ServerRoster two = server(2, "key-a", shared, true, "0.4.0");
        one.start();
        two.start();
        two.stop();
        assertThat(one.list()).extracting(BaobabServer::port).containsExactly(1);
        assertThat(shared.resolve(ServerRoster.MARKERS)).isDirectoryNotContaining(path -> path.getFileName().toString().equals(two.thisServer().id()));
    }

    @Test
    void onlyThoseAllowedSeeTheServers() {
        ServerRoster guarded = new ServerRoster(store, () -> null, null, true, "0.4.0", "host", 1, Clock.systemUTC(),
                () -> { throw new BaobabPermissionDeniedException("no"); });
        assertThatThrownBy(guarded::list).isInstanceOf(BaobabPermissionDeniedException.class);
        assertThatThrownBy(guarded::problems).isInstanceOf(BaobabPermissionDeniedException.class);
    }

    @Test
    void cacheUseIsAddedUpAcrossServersAndClearedWhereverItWasUsed() {
        java.util.List<java.util.Collection<String>> cleared = new java.util.ArrayList<>();
        ServerRoster one = server(1, "key-a", null, true, "0.4.0").caches(
                () -> java.util.List.of(new com.baobab.core.cache.CacheUse("billing.rates", 8, 2, java.util.List.of("alpha"))),
                (name, scopes) -> { cleared.add(scopes); return 5L; });
        ServerRoster two = server(2, "key-a", null, true, "0.4.0").caches(
                () -> java.util.List.of(new com.baobab.core.cache.CacheUse("billing.rates", 1, 1, java.util.List.of("beta")),
                        new com.baobab.core.cache.CacheUse("task.progress", 0, 1, java.util.List.of("alpha"))),
                (name, scopes) -> 0L);
        one.start();
        two.start();
        assertThat(one.caches()).extracting(com.baobab.core.cache.CacheUse::name).containsExactly("billing.rates", "task.progress");
        assertThat(one.caches().get(0).hits()).isEqualTo(9);
        assertThat(one.caches().get(0).misses()).isEqualTo(3);
        assertThat(one.clearCache("billing.rates")).isEqualTo(5);
        assertThat(cleared).singleElement().satisfies(scopes -> assertThat(scopes).containsExactlyInAnyOrder("alpha", "beta"));
        assertThat(one.clearCache("never.used")).isZero();
    }
}
