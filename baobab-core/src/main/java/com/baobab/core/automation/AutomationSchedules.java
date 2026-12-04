package com.baobab.core.automation;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabMdcScope;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Fixed-interval schedules with a durable cursor. Each slot submits one run with the business key
 * {@code schedule:<name>:<slot>}, so a crash after acceptance replays the same run rather than starting another.
 */
public final class AutomationSchedules {
    private static final Duration SLOT_LEASE = Duration.ofSeconds(30);

    private final JdbcAutomationStore store;
    private final AutomationEngine engine;
    private final List<AutomationSchedule> schedules;
    private final Clock clock;

    private record Slot(Instant next, Instant pending, Instant lease) {}

    public AutomationSchedules(JdbcAutomationStore store, AutomationEngine engine, List<AutomationSchedule> schedules, Clock clock) {
        this.store = store;
        this.engine = engine;
        this.schedules = List.copyOf(schedules);
        this.clock = clock;
        for (var schedule : schedules) {
            try {
                store.jdbc().update("INSERT INTO baobab_automation_schedule(tenant,name,next_at) VALUES(?,?,?)",
                        schedule.tenant(), schedule.name(), at(schedule.firstAt()));
            } catch (DuplicateKeyException exists) {
                // Keep the durable cursor across restarts.
            }
        }
    }

    public void tick() {
        for (var schedule : schedules) {
            var identity = new TenantExecution(schedule.tenant(), schedule.actor(), Set.of(), false);
            try (var logs = BaobabMdcScope.execution(identity, "automation-schedule:" + schedule.name())) {
                TenantContext.runAs(identity, () -> tick(schedule));
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(getClass()).warn("Automation schedule {} deferred ({})", schedule.name(), failure.getClass().getSimpleName());
            }
        }
    }

    private void tick(AutomationSchedule s) {
        String owner = UUID.randomUUID().toString();
        Instant slot = store.atomic(() -> {
            Slot row = store.jdbc().queryForObject(
                    "SELECT next_at, pending_at, lease_until FROM baobab_automation_schedule WHERE tenant=? AND name=? FOR UPDATE",
                    (rs, n) -> new Slot(instant(rs.getObject(1, OffsetDateTime.class)), instant(rs.getObject(2, OffsetDateTime.class)),
                            instant(rs.getObject(3, OffsetDateTime.class))), s.tenant(), s.name());
            Instant now = clock.instant();
            if (row.lease != null && row.lease.isAfter(now)) return null;
            Instant due = row.pending != null ? row.pending : row.next;
            if (due.isAfter(now)) return null;
            if (row.pending == null && s.catchUp() == AutomationSchedule.CatchUp.LATEST)
                due = due.plusSeconds((Duration.between(due, now).getSeconds() / s.intervalSeconds()) * s.intervalSeconds());
            if (row.pending == null && store.active(s.tenant(), s.definition().name())) {
                if (s.overlap() != AutomationSchedule.Overlap.QUEUE)
                    store.jdbc().update("UPDATE baobab_automation_schedule SET next_at=?, outcome=? WHERE tenant=? AND name=?",
                            at(due.plusSeconds(s.intervalSeconds())), s.overlap().name(), s.tenant(), s.name());
                return null;
            }
            store.jdbc().update("UPDATE baobab_automation_schedule SET pending_at=?, owner=?, lease_until=? WHERE tenant=? AND name=?",
                    at(due), owner, at(now.plus(SLOT_LEASE)), s.tenant(), s.name());
            return due;
        });
        if (slot == null) return;
        engine.submit(s.definition(), "schedule:" + s.name() + ":" + slot, Map.of("scheduledAt", slot.toString()));
        store.jdbc().update("UPDATE baobab_automation_schedule SET next_at=?, pending_at=NULL, owner=NULL, lease_until=NULL, outcome='ACCEPTED' "
                + "WHERE tenant=? AND name=? AND owner=?", at(slot.plusSeconds(s.intervalSeconds())), s.tenant(), s.name(), owner);
    }

    private static OffsetDateTime at(Instant value) { return value.atOffset(ZoneOffset.UTC); }

    private static Instant instant(OffsetDateTime value) { return value == null ? null : value.toInstant(); }
}
