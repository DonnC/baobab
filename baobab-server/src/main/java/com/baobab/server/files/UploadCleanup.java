package com.baobab.server.files;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.utils.BaobabConstants;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Removes what was uploaded and never used: files of forms that were never saved, after a day, and imports that were
 * uploaded but never started, after a week, with their files. Deletes go through the File service, so the stored
 * bytes go too.
 */
@Component("uploadCleanup")
@Slf4j
public class UploadCleanup {
    private final ExpiredDocumentPurger purger;
    private final JdbcTemplate jdbc;
    private final int draftHours;
    private final int importDays;

    public UploadCleanup(ExpiredDocumentPurger purger, JdbcTemplate jdbc,
                         @Value("${baobab.files.draft-retention-hours:24}") int draftHours,
                         @Value("${baobab.imports.unstarted-retention-days:7}") int importDays) {
        this.purger = purger;
        this.jdbc = jdbc;
        this.draftHours = Math.max(1, draftHours);
        this.importDays = Math.max(1, importDays);
    }

    @BaobabJob(schedule = "@daily", description = "Removes files of forms never saved (after a day) and imports never started (after a week).")
    public void removeUnused() {
        int files = removeDraftFiles(LocalDateTime.now().minusHours(draftHours));
        int imports = removeUnstartedImports(Instant.now().minus(importDays, ChronoUnit.DAYS));
        if (files + imports > 0) log.info("Removed {} unsaved upload(s) and {} unstarted import(s)", files, imports);
    }

    public int removeDraftFiles(LocalDateTime cutoff) {
        return purger.purge(BaobabConstants.Resources.FILE, List.of(
                new FilterCriterion(BaobabConstants.FileFields.ATTACHMENT_DRAFT_ID, SqlFilterOperator.NE, null),
                new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff)));
    }

    int removeUnstartedImports(Instant cutoff) {
        List<Map<String, Object>> runs;
        try {
            runs = jdbc.queryForList("SELECT id, tenant_id, file_id FROM baobab_import_run WHERE state IN ('Uploaded','Draft','Ready') AND created_at < ?",
                    cutoff.toEpochMilli());
        } catch (org.springframework.jdbc.BadSqlGrammarException noImports) {
            return 0;
        }
        for (var run : runs) {
            Object file = run.get("file_id");
            if (file != null) purger.purge(BaobabConstants.Resources.FILE, List.of(new FilterCriterion("id", SqlFilterOperator.EQ, file.toString())));
            jdbc.update("DELETE FROM baobab_import_row WHERE run_id = ?", run.get("id"));
            jdbc.update("DELETE FROM baobab_import_run WHERE id = ?", run.get("id"));
        }
        return runs.size();
    }
}
