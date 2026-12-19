package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.NotificationRule;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.NotificationPriority;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs Notification Rules. Change rules run inside the save, so the notification is recorded with the change and sent
 * after commit. Date rules run hourly and send once per document and day. A broken rule is logged and skipped; it
 * never stops anyone saving.
 */
@Component
public class NotificationRules {
    private static final Logger log = LoggerFactory.getLogger(NotificationRules.class);
    private static final Duration CACHE = Duration.ofSeconds(30);
    private static final int MAX_DATED = 1000;

    private final NotificationRuleService rules;
    private final NotificationService notifications;
    private final GenericDocumentService documents;
    private final BResourceRegistry registry;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    /** Each change rule sends inside a savepoint, so a broken rule rolls back only its own notification. */
    private final org.springframework.transaction.support.TransactionTemplate ruleSavepoint;
    private final Map<String, Cached> byTenant = new ConcurrentHashMap<>();

    private record Cached(Instant until, long generation, List<NotificationRule> rules) {
    }

    public NotificationRules(NotificationRuleService rules, NotificationService notifications, GenericDocumentService documents,
                             BResourceRegistry registry, JdbcTemplate jdbc, BaobabDB db, HookManager hooks,
                             org.springframework.transaction.PlatformTransactionManager transactions) {
        this.rules = rules;
        this.notifications = notifications;
        this.documents = documents;
        this.registry = registry;
        this.jdbc = jdbc;
        this.db = db;
        this.ruleSavepoint = new org.springframework.transaction.support.TransactionTemplate(transactions);
        this.ruleSavepoint.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::onSave);
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, this::onDelete);
    }

    private void onSave(Document saved, HookContext context) {
        if (saved instanceof BaobabDocument document) run(document, context, false);
    }

    private void onDelete(Document deleted, HookContext context) {
        BaobabDocument document = deleted instanceof BaobabDocument found ? found : context.document();
        if (document != null) run(document, context, true);
    }

    private void run(BaobabDocument document, HookContext context, boolean deleted) {
        String type = context.documentType() != null ? context.documentType() : document.getResourceType();
        String tenant = context.tenantId() != null ? context.tenantId() : TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        if (type == null || tenant == null || type.startsWith("Notification") || BaobabConstants.Resources.USER_NOTIFICATION.equals(type)) return;
        for (NotificationRule rule : rules(tenant)) {
            if (!type.equals(rule.getDocumentType())) continue;
            try {
                if (fires(rule, document, context.oldDocument(), deleted))
                    ruleSavepoint.executeWithoutResult(status -> send(rule, document, null));
            } catch (org.springframework.dao.DataAccessException failure) {
                throw failure;   // the notification commits with the change, or neither does
            } catch (RuntimeException failure) {
                log.warn("Notification Rule {} skipped for {} {}: {}", rule.getRuleName(), type, document.getName(), failure.getMessage());
            }
        }
    }

    private boolean fires(NotificationRule rule, BaobabDocument document, BaobabDocument old, boolean deleted) {
        boolean trigger = switch (rule.getTriggerType()) {
            case NotificationRuleService.NEW -> !deleted && old == null;
            case NotificationRuleService.SAVE -> !deleted;
            case NotificationRuleService.DELETE -> deleted;
            case NotificationRuleService.VALUE_CHANGE -> !deleted && changed(rule, document, old);
            default -> false;
        };
        return trigger && matches(rules.conditions(rule), document);
    }

    private static boolean changed(NotificationRule rule, BaobabDocument document, BaobabDocument old) {
        Object now = document.fieldValue(rule.getField());
        Object before = old == null ? null : old.fieldValue(rule.getField());
        if (Objects.equals(text(now), text(before))) return false;
        return rule.getChangedTo() == null || rule.getChangedTo().isBlank() || rule.getChangedTo().trim().equals(text(now));
    }

    static boolean matches(List<List<Object>> conditions, BaobabDocument document) {
        for (List<Object> condition : conditions) {
            if (!holds(document.fieldValue(String.valueOf(condition.get(0))), String.valueOf(condition.get(1)), condition.get(2))) return false;
        }
        return true;
    }

    static boolean holds(Object actual, String operator, Object expected) {
        String value = text(actual);
        return switch (operator) {
            case "is" -> "not set".equalsIgnoreCase(String.valueOf(expected)) ? value == null : value != null;
            case "=" -> value != null && compare(value, expected) == 0;
            case "!=" -> value == null || compare(value, expected) != 0;
            case ">" -> value != null && compare(value, expected) > 0;
            case ">=" -> value != null && compare(value, expected) >= 0;
            case "<" -> value != null && compare(value, expected) < 0;
            case "<=" -> value != null && compare(value, expected) <= 0;
            case "like" -> value != null && value.toLowerCase().contains(String.valueOf(expected).replace("%", "").toLowerCase());
            case "in" -> value != null && (expected instanceof Collection<?> options
                    ? options.stream().map(String::valueOf).anyMatch(value::equals)
                    : List.of(String.valueOf(expected).split("\\s*,\\s*")).contains(value));
            default -> false;
        };
    }

    private static int compare(String value, Object expected) {
        String other = text(expected);
        if (other == null) return 1;
        if ("true".equals(other) || "false".equals(other)) {
            String flag = "1".equals(value) ? "true" : "0".equals(value) ? "false" : value;
            return flag.equalsIgnoreCase(other) ? 0 : 1;
        }
        try {
            return new BigDecimal(value).compareTo(new BigDecimal(other));
        } catch (NumberFormatException notNumbers) {
            return value.compareTo(other);
        }
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private void send(NotificationRule rule, BaobabDocument document, String dedupeKey) {
        String type = rule.getDocumentType();
        String event = "rule:" + rule.getRuleName();
        notifications.send(new NotificationRequest(event, rules.channelTypes(rule), null, rules.recipients(rule),
                blank(rule.getTemplate()) ? rule.getSubject() : null, blank(rule.getTemplate()) ? rule.getBody() : null, null, null,
                type, document.getName(), Map.of(), NotificationPriority.NORMAL, dedupeKey, Duration.ofDays(2), "rule", null,
                blank(rule.getTemplate()) ? null : rule.getTemplate(), false), document);
    }

    private List<NotificationRule> rules(String tenant) {
        Cached cached = byTenant.get(tenant);
        long generation = rules.generation();
        if (cached != null && cached.until().isAfter(Instant.now()) && cached.generation() == generation) return cached.rules();
        List<NotificationRule> enabled = rules.getList(BaobabConstants.Resources.NOTIFICATION_RULE,
                List.of(new FilterCriterion("enabled", SqlFilterOperator.EQ, true)), 1000, 0);
        byTenant.put(tenant, new Cached(Instant.now().plus(CACHE), generation, List.copyOf(enabled)));
        return enabled;
    }

    /** Date rules: documents whose date field is today plus or minus the rule's days. */
    @Scheduled(cron = "${baobab.notifications.date-rules-cron:0 7 * * * *}")
    public void runDateRules() {
        List<Map<String, Object>> due;
        try {
            due = jdbc.queryForList("SELECT DISTINCT tenant_id FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_RULE) + " WHERE enabled = ? AND trigger_type IN (?, ?)",
                    true, NotificationRuleService.DAYS_BEFORE, NotificationRuleService.DAYS_AFTER);
        } catch (org.springframework.dao.DataAccessException notReady) {
            return;
        }
        for (Map<String, Object> row : due) {
            String tenant = String.valueOf(row.get("tenant_id"));
            TenantContext.runAs(TenantContext.system(tenant), () -> runDateRules(LocalDate.now(ZoneId.systemDefault())));
        }
    }

    /** Runs the date rules of the current workspace for a day. */
    public void runDateRules(LocalDate today) {
        for (NotificationRule rule : rules.getList(BaobabConstants.Resources.NOTIFICATION_RULE,
                List.of(new FilterCriterion("enabled", SqlFilterOperator.EQ, true)), 1000, 0)) {
            boolean before = NotificationRuleService.DAYS_BEFORE.equals(rule.getTriggerType());
            if (!before && !NotificationRuleService.DAYS_AFTER.equals(rule.getTriggerType())) continue;
            try {
                int days = rule.getDays() == null ? 0 : rule.getDays();
                LocalDate target = before ? today.plusDays(days) : today.minusDays(days);
                for (BaobabDocument document : dated(rule, target)) {
                    if (!matches(rules.conditions(rule), document)) continue;
                    send(rule, document, "rule:" + rule.getRuleName() + ":" + document.getName() + ":" + target);
                }
            } catch (RuntimeException failure) {
                log.warn("Notification Rule {} skipped: {}", rule.getRuleName(), failure.getMessage());
            }
        }
    }

    private List<BaobabDocument> dated(NotificationRule rule, LocalDate day) {
        BFieldType type = registry.getRequired(rule.getDocumentType()).fields().stream()
                .filter(field -> field.fieldname().equals(rule.getField())).findFirst().orElseThrow().fieldtype();
        List<FilterCriterion> filters = new ArrayList<>();
        if (type == BFieldType.DATE) {
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.EQ, day));
        } else {
            ZoneId zone = ZoneId.systemDefault();
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.GTE, day.atStartOfDay(zone).toInstant()));
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.LT, day.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        return new ArrayList<>(documents.getList(rule.getDocumentType(), filters, MAX_DATED, 0));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
