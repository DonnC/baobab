package com.baobab.server.notification;

import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabJsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * SMS and WhatsApp channels became one Phone type. Moves stored channels, templates, preferences and rule channel
 * lists from {@code sms} or {@code whatsapp} to {@code phone}, once per database (recorded in the schema ledger).
 * Only whole type names change; a custom channel named, say, {@code sms-gateway} is left alone. Delivery history keeps
 * the type it was sent with.
 */
@Component
class PhoneChannelUpgrade {
    private static final Logger log = LoggerFactory.getLogger(PhoneChannelUpgrade.class);

    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabSqlDialect dialect;
    private final BaobabMigrationService ledger;
    private static final String DONE = "upgrade/phone-channel";

    PhoneChannelUpgrade(JdbcTemplate jdbc, BResourceRegistry registry, BaobabListQueryPlanner planner,
                        BaobabMigrationService ledger) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.dialect = planner.sqlDialect();
        this.ledger = ledger;
    }

    @EventListener(ApplicationReadyEvent.class)
    void run() {
        if (ledger.alreadyApplied(DONE, "1")) return;
        move();
        ledger.markApplied(DONE, "1");
    }

    /** The move itself; touches only rows still on an old whole name. */
    void move() {
        int moved = 0;
        for (String type : List.of(BaobabConstants.Resources.NOTIFICATION_CHANNEL, BaobabConstants.Resources.NOTIFICATION_TEMPLATE,
                BaobabConstants.Resources.NOTIFICATION_PREFERENCE)) {
            String table = table(type);
            if (table != null) moved += jdbc.update("UPDATE " + table + " SET channel_type = ? WHERE LOWER(channel_type) IN ('sms', 'whatsapp')",
                    NotificationChannels.PHONE);
        }
        String rules = table(BaobabConstants.Resources.NOTIFICATION_RULE);
        if (rules != null) {
            String channels = dialect.jsonTextExpression(null, "channels");
            List<Object[]> found = new ArrayList<>();
            jdbc.query("SELECT id, additional_data FROM " + rules + " WHERE LOWER(" + channels + ") LIKE '%sms%' OR LOWER(" + channels + ") LIKE '%whatsapp%'",
                    row -> { found.add(new Object[] {row.getObject(1), BaobabJsonUtils.columnText(row.getObject(2))}); });
            for (Object[] rule : found) {
                Map<String, Object> data = BaobabJsonUtils.toMap((String) rule[1]);
                Object stored = data.get("channels");
                List<String> before = BaobabFieldValues.stringList(stored);
                LinkedHashSet<String> renamed = new LinkedHashSet<>();
                before.forEach(value -> renamed.add(NotificationChannels.normalize(value)));
                if (List.copyOf(renamed).equals(before)) continue;
                data.put("channels", stored instanceof List<?> ? List.copyOf(renamed) : String.join("\n", renamed));
                moved += jdbc.update("UPDATE " + rules + " SET additional_data = " + dialect.jsonParameter() + " WHERE id = ?",
                        BaobabJsonUtils.toJson(data), rule[0]);
            }
        }
        if (moved > 0) log.info("Moved {} notification settings from SMS or WhatsApp to the Phone channel type", moved);
    }

    private String table(String type) {
        return registry.find(type).map(BResourceDefinition::tableName).filter(name -> name != null && !name.isBlank())
                .map(dialect::tableName).orElse(null);
    }
}
