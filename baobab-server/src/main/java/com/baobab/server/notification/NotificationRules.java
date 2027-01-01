package com.baobab.server.notification;

import com.baobab.core.Baobab;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.utils.BaobabConditions;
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
import com.baobab.core.utils.BaobabFieldValues;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs Notification Rules. Change rules run inside the save, so the notification is recorded with the change and sent
 * after commit. Date rules run hourly and send once per document and day. A broken rule is logged and skipped; it
 * never stops anyone saving.
 */
@Component
public class NotificationRules {
    private static final Logger log = LoggerFactory.getLogger(NotificationRules.class);
    private static final Duration CACHE = Duration.ofSeconds(30);

    private final NotificationRuleService rules;
    private final NotificationService notifications;
    private final GenericDocumentService documents;
    private final BResourceRegistry registry;
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    /** Each change rule sends inside a savepoint, so a broken rule rolls back only its own notification. */
    private final TransactionTemplate ruleSavepoint;
    private final Map<String, Cached> byTenant = new ConcurrentHashMap<>();

    private record Cached(Instant until, long generation, List<NotificationRule> rules) {
    }

    public NotificationRules(NotificationRuleService rules, NotificationService notifications, GenericDocumentService documents,
                             BResourceRegistry registry, JdbcTemplate jdbc, BaobabDB db, HookManager hooks,
                             PlatformTransactionManager transactions) {
        this.rules = rules;
        this.notifications = notifications;
        this.documents = documents;
        this.registry = registry;
        this.jdbc = jdbc;
        this.db = db;
        this.ruleSavepoint = new TransactionTemplate(transactions);
        this.ruleSavepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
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
            } catch (DataAccessException failure) {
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
        return BaobabConditions.matches(conditions, document);
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private void send(NotificationRule rule, BaobabDocument document, String dedupeKey) {
        send(rule, document, dedupeKey, Map.of(), null);
    }

    private void send(NotificationRule rule, BaobabDocument document, String dedupeKey, Map<String, Object> data, String link) {
        String type = rule.getDocumentType();
        String event = "rule:" + rule.getRuleName();
        Map<String, Object> values = new LinkedHashMap<>(data);
        values.putAll(printout(rule));
        notifications.send(new NotificationRequest(event, rules.channelTypes(rule), null, rules.recipients(rule),
                blank(rule.getTemplate()) ? rule.getSubject() : null, blank(rule.getTemplate()) ? rule.getBody() : null, null, link,
                type, document.getName(), values, NotificationPriority.NORMAL, dedupeKey, Duration.ofDays(2), "rule", null,
                blank(rule.getTemplate()) ? null : rule.getTemplate(), false, asWorkspace(rule)), document);
    }

    /** The enabled Report sent rules whose conditions hold for this Report Schedule, as the current workspace. */
    public List<NotificationRule> reportSent(BaobabDocument schedule) {
        String tenant = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        if (tenant == null) return List.of();
        List<NotificationRule> found = new ArrayList<>();
        for (NotificationRule rule : rules(tenant)) {
            if (!BaobabConstants.Resources.REPORT_SCHEDULE.equals(rule.getDocumentType())
                    || !NotificationRuleService.REPORT_SENT.equals(rule.getTriggerType())) continue;
            try {
                if (matches(rules.conditions(rule), schedule)) found.add(rule);
            } catch (RuntimeException broken) {
                log.warn("Notification Rule {} skipped for Report Schedule {}: {}", rule.getRuleName(), schedule.getName(), broken.getMessage());
            }
        }
        return found;
    }

    /** Who a rule names, before people are looked up. */
    public List<Recipient> recipients(NotificationRule rule) {
        return rules.recipients(rule);
    }

    /** Sends a Report sent rule for a schedule's run, with the run's values for its template and a link to the file. */
    public void sendReportSent(NotificationRule rule, BaobabDocument schedule, Map<String, Object> data, String link, String dedupeKey) {
        send(rule, schedule, dedupeKey, data, link);
    }

    /** True when the rule attaches its printout printed as the workspace: one complete PDF for every recipient. */
    static boolean asWorkspace(NotificationRule rule) {
        return BaobabFieldValues.isTruthy(rule.fieldValue("attach_printout"))
                && PRINTED_AS_WORKSPACE.equals(String.valueOf(rule.fieldValue("printout_as")));
    }

    /** The Printed as choice that prints one complete PDF for everyone. */
    static final String PRINTED_AS_WORKSPACE = "The workspace";

    /** Asks for the record's printout when the rule attaches it. */
    private static Map<String, Object> printout(NotificationRule rule) {
        if (!BaobabFieldValues.isTruthy(rule.fieldValue("attach_printout"))) return Map.of();
        Object layout = rule.fieldValue("printout_layout");
        return Map.of(ChannelAttachment.PRINTOUT, layout == null ? "" : String.valueOf(layout).trim());
    }

    private List<NotificationRule> rules(String tenant) {
        Cached cached = byTenant.get(tenant);
        long generation = rules.generation();
        if (cached != null && cached.until().isAfter(Instant.now()) && cached.generation() == generation) return cached.rules();
        List<NotificationRule> enabled = enabledRules();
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
        } catch (DataAccessException notReady) {
            return;
        }
        for (Map<String, Object> row : due) {
            String tenant = String.valueOf(row.get("tenant_id"));
            TenantContext.runAs(TenantContext.system(tenant), () -> runDateRules(Baobab.settings().today()));
        }
    }

    /** Runs the date rules of the current workspace for a day. */
    public void runDateRules(LocalDate today) {
        for (NotificationRule rule : enabledRules()) {
            boolean before = NotificationRuleService.DAYS_BEFORE.equals(rule.getTriggerType());
            if (!before && !NotificationRuleService.DAYS_AFTER.equals(rule.getTriggerType())) continue;
            try {
                int days = rule.getDays() == null ? 0 : rule.getDays();
                LocalDate target = before ? today.plusDays(days) : today.minusDays(days);
                // Every record dated that day, a page at a time: none is left without its notice.
                BaobabPages.each((filters, order, size) -> documents.getList(rule.getDocumentType(), filters, order, size, 0),
                        dated(rule, target), BaobabPages.defaultSize(), page -> {
                            for (BaobabDocument document : page) {
                                if (!matches(rules.conditions(rule), document)) continue;
                                send(rule, document, "rule:" + rule.getRuleName() + ":" + document.getName() + ":" + target);
                            }
                        });
            } catch (RuntimeException failure) {
                log.warn("Notification Rule {} skipped: {}", rule.getRuleName(), failure.getMessage());
            }
        }
    }

    /** Every enabled rule of the workspace, read a page at a time. */
    private List<NotificationRule> enabledRules() {
        return BaobabPages.all((filters, order, size) -> rules.getList(BaobabConstants.Resources.NOTIFICATION_RULE, filters, order, size, 0),
                List.of(new FilterCriterion("enabled", SqlFilterOperator.EQ, true)));
    }

    /** The conditions for records whose date field falls on {@code day}. */
    private List<FilterCriterion> dated(NotificationRule rule, LocalDate day) {
        BFieldType type = registry.getRequired(rule.getDocumentType()).fields().stream()
                .filter(field -> field.fieldname().equals(rule.getField())).findFirst().orElseThrow().fieldtype();
        List<FilterCriterion> filters = new ArrayList<>();
        if (type == BFieldType.DATE) {
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.EQ, day));
        } else {
            ZoneId zone = Baobab.settings().regional().timeZone();
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.GTE, day.atStartOfDay(zone).toInstant()));
            filters.add(new FilterCriterion(rule.getField(), SqlFilterOperator.LT, day.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        return filters;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
