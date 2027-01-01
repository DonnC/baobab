package com.baobab.server.bot;

import com.baobab.core.bot.BotHold;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.utils.BaobabJsonUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Holds on named targets, one group per workspace in the shared store (Redis), each hold with its own expiry so every
 * server sees it and it ends by itself.
 */
@Component
class BotHolds {
    static final Duration LONGEST = Duration.ofDays(7);
    private static final String KIND = "bot-hold";

    private final BaobabSharedStore store;

    BotHolds(BaobabSharedStore store) {
        this.store = store;
    }

    void put(String target, Duration time, String reason) {
        String name = SharedKeys.checked(target, "target");
        if (time == null || time.isNegative() || time.isZero() || time.compareTo(LONGEST) > 0) {
            throw new BaobabValidationException("A hold lasts from a second to 7 days.");
        }
        String by = TenantContext.current().map(execution -> execution.userId()).orElse("system");
        BotHold hold = new BotHold(name, Instant.now().plus(time), reason == null ? "" : reason, by == null ? "system" : by);
        store.entryPut(key(), name, BaobabJsonUtils.toJson(hold), time);
    }

    void release(String target) {
        store.entryDelete(key(), target);
    }

    Optional<BotHold> get(String target) {
        String value = store.entries(key()).get(target);
        if (value == null) return Optional.empty();
        BotHold hold = BaobabJsonUtils.fromJson(value, BotHold.class);
        return hold.until().isAfter(Instant.now()) ? Optional.of(hold) : Optional.empty();
    }

    /** The first hold in force on any of {@code targets}. */
    Optional<BotHold> anyOf(List<String> targets) {
        if (targets.isEmpty()) return Optional.empty();
        Map<String, String> all = store.entries(key());
        for (String target : targets) {
            String value = all.get(target);
            if (value == null) continue;
            BotHold hold = BaobabJsonUtils.fromJson(value, BotHold.class);
            if (hold.until().isAfter(Instant.now())) return Optional.of(hold);
        }
        return Optional.empty();
    }

    List<BotHold> all() {
        List<BotHold> holds = new ArrayList<>();
        Instant now = Instant.now();
        for (String value : store.entries(key()).values()) {
            BotHold hold = BaobabJsonUtils.fromJson(value, BotHold.class);
            if (hold.until().isAfter(now)) holds.add(hold);
        }
        holds.sort(Comparator.comparing(BotHold::target));
        return holds;
    }

    private static String key() {
        return SharedKeys.of(TenantContext.requireTenantId(), KIND, "all", "targets");
    }
}
