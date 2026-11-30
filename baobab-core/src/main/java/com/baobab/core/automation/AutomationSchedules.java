package com.baobab.core.automation;

import com.baobab.core.security.*;
import org.springframework.dao.DuplicateKeyException;
import java.time.*;
import java.util.*;

/** Durable slot cursor/receipt; a crash after acceptance replays the same instance key, not a new operation. */
public final class AutomationSchedules {
    private final JdbcAutomationStore store;
    private final AutomationEngine engine;
    private final List<AutomationSchedule> schedules;
    private final Clock clock;
    private record Slot(String next, String pending, String owner, String lease) {}
    public AutomationSchedules(JdbcAutomationStore store, AutomationEngine engine, List<AutomationSchedule> schedules, Clock clock) {
        this.store = store; this.engine = engine; this.schedules = List.copyOf(schedules); this.clock = clock;
        store.jdbc().execute("CREATE TABLE IF NOT EXISTS baobab_automation_schedule (tenant VARCHAR(120) NOT NULL, name VARCHAR(100) NOT NULL, next_at VARCHAR(40) NOT NULL, pending_at VARCHAR(40), owner VARCHAR(36), lease_until VARCHAR(40), outcome VARCHAR(40), PRIMARY KEY(tenant,name))");
        for (var schedule : schedules) {
            try { store.jdbc().update("INSERT INTO baobab_automation_schedule(tenant,name,next_at) VALUES(?,?,?)", schedule.tenant(), schedule.name(), schedule.firstAt().toString()); }
            catch (DuplicateKeyException exists) { /* Preserve durable cursor across restarts. */ }
        }
    }
    public void tick() {
        for (var s : schedules) {
            var identity = new TenantExecution(s.tenant(), s.actor(), Set.of(), false);
            try (var logs = com.baobab.core.utils.BaobabMdcScope.execution(identity, "automation-schedule:" + s.name())) {
                TenantContext.runAs(identity, () -> tick(s));
            }
            catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Automation schedule {} deferred ({})", s.name(), failure.getClass().getSimpleName());
            }
        }
    }
    private void tick(AutomationSchedule s) {
        String owner = UUID.randomUUID().toString();
        Instant slot = store.atomic(() -> {
            Slot row = store.jdbc().queryForObject("SELECT next_at,pending_at,owner,lease_until FROM baobab_automation_schedule WHERE tenant=? AND name=? FOR UPDATE",
                (rs, n) -> new Slot(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)), s.tenant(), s.name());
            if (row.lease != null && Instant.parse(row.lease).isAfter(clock.instant())) return null;
            Instant due = Instant.parse(row.pending != null ? row.pending : row.next);
            if (due.isAfter(clock.instant())) return null;
            if (row.pending == null && s.catchUp() == AutomationSchedule.CatchUp.LATEST)
                due = due.plusSeconds((Duration.between(due, clock.instant()).getSeconds() / s.intervalSeconds()) * s.intervalSeconds());
            if (row.pending == null && store.active(s.tenant(), s.definition().name())) {
                if (s.overlap() != AutomationSchedule.Overlap.QUEUE)
                    store.jdbc().update("UPDATE baobab_automation_schedule SET next_at=?,outcome=? WHERE tenant=? AND name=?",
                        due.plusSeconds(s.intervalSeconds()).toString(), s.overlap().name(), s.tenant(), s.name());
                return null;
            }
            store.jdbc().update("UPDATE baobab_automation_schedule SET pending_at=?,owner=?,lease_until=? WHERE tenant=? AND name=?",
                due.toString(), owner, clock.instant().plusSeconds(30).toString(), s.tenant(), s.name());
            return due;
        });
        if (slot == null) return;
        engine.submit(s.definition(), "schedule:" + s.name() + ":" + slot, Map.of("scheduledAt", slot.toString()));
        store.jdbc().update("UPDATE baobab_automation_schedule SET next_at=?,pending_at=NULL,owner=NULL,lease_until=NULL,outcome='ACCEPTED' WHERE tenant=? AND name=? AND owner=?",
            slot.plusSeconds(s.intervalSeconds()).toString(), s.tenant(), s.name(), owner);
    }
}
