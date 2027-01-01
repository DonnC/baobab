package com.baobab.server.backup;

import java.util.List;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.Baobab;
import com.baobab.core.backup.BaobabBackups;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.progress.ProgressState;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The server backs the site up on its schedule as a background job, once per time slot, and a System Manager can ask for one. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SiteBackupsIntegrationTest {
    private static final TenantExecution MANAGER = new TenantExecution("default", BaobabSecurityService.ADMIN_EMAIL, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);
    private static final TenantExecution CLERK = new TenantExecution("default", "clerk@example.com", Set.of("Employee"), false);

    @TempDir
    static Path folder;

    @DynamicPropertySource
    static void backups(DynamicPropertyRegistry properties) {
        properties.add("baobab.backup.folder", () -> folder.toString());
    }

    @Autowired SiteBackups backups;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @Test
    void theSlotIsTheLastTimeOfDayInTheSitesZone() {
        BaobabSettings.Backups at1 = new BaobabSettings.Backups(true, LocalTime.of(1, 0), true, 30, 3);
        ZoneId harare = ZoneId.of("Africa/Harare");
        assertThat(SiteBackups.lastSlot(at1, harare, Instant.parse("2026-12-30T22:30:00Z"))).isEqualTo(Instant.parse("2026-12-29T23:00:00Z"));
        assertThat(SiteBackups.lastSlot(at1, harare, Instant.parse("2026-12-29T22:59:00Z"))).isEqualTo(Instant.parse("2026-12-28T23:00:00Z"));
    }

    @Test
    void eachSlotIsQueuedOnceHoweverManyChecksAndServersSeeIt() {
        jdbc.update("DELETE FROM baobab_backup_run");
        backups.queueDue();
        // A new site waits for the next time of day.
        assertThat(jdbc.queryForList("SELECT status FROM baobab_backup_run", String.class)).containsExactly("Skipped");

        jdbc.update("UPDATE baobab_backup_run SET slot = 'scheduled-2000-01-01T00:00:00Z'");
        backups.queueDue();
        backups.queueDue();
        backups.queueDue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_backup_run WHERE slot <> 'scheduled-2000-01-01T00:00:00Z'", Integer.class)).isEqualTo(1);
        waitForRuns();
    }

    @Test
    void aSystemManagerCanAskForABackupAndSeesItListed() throws Exception {
        waitForRuns();
        assertThatThrownBy(() -> TenantContext.runAs(CLERK, () -> Baobab.backups().backUpNow())).isInstanceOf(RuntimeException.class);

        String job = TenantContext.callAs(MANAGER, () -> Baobab.backups().backUpNow());
        assertThat(job).isNotBlank();
        assertThatThrownBy(() -> TenantContext.runAs(MANAGER, () -> Baobab.backups().backUpNow())).isInstanceOf(BaobabConflictException.class);
        waitForRuns();

        var steps = TenantContext.callAs(MANAGER, () -> progress.read("backup:" + job)).orElseThrow();
        assertThat(steps.state()).isEqualTo(ProgressState.State.DONE);
        assertThat(steps.owner()).isEqualTo(BaobabSecurityService.ADMIN_EMAIL);
        assertThat(steps.message()).startsWith("Backup saved: ");

        BaobabBackups.Status status = TenantContext.callAs(MANAGER, () -> Baobab.backups().status());
        assertThat(status.runs()).anySatisfy(run -> assertThat(run.status()).isEqualTo("Done"));
        assertThat(status.backups()).isNotEmpty().allSatisfy(stored -> assertThat(stored.bytes()).isPositive());
        try (Stream<Path> stored = Files.list(folder)) {
            assertThat(stored.map(file -> file.getFileName().toString())).anyMatch(name -> name.endsWith(".tar.zst")).anyMatch(name -> name.endsWith(".json"));
        }

        // The Backup document lists the same backups, read-only, to System Managers of the main workspace only.
        List<FilterCriterion> kept = List.of(new FilterCriterion("state", SqlFilterOperator.EQ, "Kept"));
        List<BaobabDocument> listed = TenantContext.callAs(MANAGER, () -> backupDocuments.getList(null, BaobabDocument.class, kept, 20, 0));
        assertThat(listed).isNotEmpty().allSatisfy(backup -> {
            assertThat(backup.getData()).containsEntry("state", "Kept").containsKey("size").containsKey("made_at");
            assertThat(backup.getData().get("made_by")).isNotNull();
        });
        assertThat(TenantContext.callAs(MANAGER, () -> backupDocuments.count(null, kept)).getAsLong()).isEqualTo(listed.size());
        String first = listed.getFirst().getName();
        assertThat(TenantContext.callAs(MANAGER, () -> backupDocuments.getDocument(null, BaobabDocument.class, first))).isPresent();
        assertThatThrownBy(() -> TenantContext.callAs(CLERK, () -> backupDocuments.getList(null, BaobabDocument.class, List.of(), 20, 0)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> TenantContext.callAs(MANAGER, () -> backupDocuments.getList(null, BaobabDocument.class,
                List.of(new FilterCriterion("size", SqlFilterOperator.LIKE, "%MB")), 20, 0))).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> TenantContext.runAs(MANAGER, () -> backupDocuments.delete(null, BaobabDocument.class, first)))
                .isInstanceOf(BaobabPermissionDeniedException.class);

        mvc.perform(get("/api/system/backups")).andExpect(status().is4xxClientError());
        mvc.perform(post("/api/system/backups/run")).andExpect(status().is4xxClientError());
    }

    @Autowired
    private BaobabProgressTracker progress;
    @Autowired
    private BackupDocuments backupDocuments;

    private void waitForRuns() {
        for (int i = 0; i < 240; i++) {
            Integer open = jdbc.queryForObject("SELECT COUNT(*) FROM baobab_backup_run WHERE status IN ('Queued', 'Running')", Integer.class);
            if (open == null || open == 0) {
                assertThat(jdbc.queryForList("SELECT message FROM baobab_backup_run WHERE status = 'Failed'", String.class)).isEmpty();
                return;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        throw new AssertionError("A backup did not finish within a minute.");
    }
}
