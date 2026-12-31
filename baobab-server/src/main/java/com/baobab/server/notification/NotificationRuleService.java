package com.baobab.server.notification;

import com.baobab.core.document.NotificationRule;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Notification Rules: send a notification when documents of a type change, or some days before or after a date. */
@Service
public class NotificationRuleService extends DocumentService<NotificationRule> {
    public static final String NEW = "New";
    public static final String SAVE = "Save";
    public static final String VALUE_CHANGE = "Value change";
    public static final String DELETE = "Delete";
    public static final String DAYS_BEFORE = "Days before";
    public static final String DAYS_AFTER = "Days after";
    /** A Report Schedule produced its file: the rule decides who gets it, on which channels, in which words. */
    public static final String REPORT_SENT = "Report sent";
    static final Set<String> TRIGGERS = Set.of(NEW, SAVE, VALUE_CHANGE, DELETE, DAYS_BEFORE, DAYS_AFTER, REPORT_SENT);
    static final Set<String> STANDARD_FIELDS = Set.of("name", "owner", "created_by", "modified_by", "created_at", "modified_at");
    static final Set<String> OPERATORS = Set.of("=", "!=", ">", ">=", "<", "<=", "like", "in", "is");

    private final BResourceRegistry registry;
    private final BaobabJsonUtils json;
    private final NotificationChannels channels;
    private final NotificationTemplateService templates;
    /** Bumped when a rule changes, so the rule engine reloads at once on this server. */
    private final AtomicLong generation = new AtomicLong();

    public NotificationRuleService(BaobabDB db, BResourceRegistry registry, BaobabJsonUtils json,
                                   @Lazy NotificationChannels channels, @Lazy NotificationTemplateService templates) {
        super(db, registry, NotificationRule.class);
        this.registry = registry;
        this.json = json;
        this.channels = channels;
        this.templates = templates;
    }

    public long generation() {
        return generation.get();
    }

    @Override
    protected void validate(NotificationRule rule) {
        rule.setRuleName(trimmed(rule.getRuleName()));
        rule.setDocumentType(trimmed(rule.getDocumentType()));
        rule.setField(trimmed(rule.getField()));
        rule.setTemplate(trimmed(rule.getTemplate()));
        if (rule.getRuleName() == null) throw new BaobabValidationException("Name is required.");
        if (rule.getDocumentType() == null) throw new BaobabValidationException("Document Type is required.");
        BResourceDefinition definition = registry.find(rule.getDocumentType())
                .orElseThrow(() -> new BaobabValidationException("Unknown document type " + rule.getDocumentType() + "."));
        if (rule.getDocumentType().startsWith("Notification") || BaobabConstants.Resources.USER_NOTIFICATION.equals(rule.getDocumentType()))
            throw new BaobabValidationException("Notification records cannot have notification rules.");
        if (rule.getTriggerType() == null) rule.setTriggerType(NEW);
        if (!TRIGGERS.contains(rule.getTriggerType())) throw new BaobabValidationException("Unknown trigger " + rule.getTriggerType() + ".");
        if (REPORT_SENT.equals(rule.getTriggerType()) != BaobabConstants.Resources.REPORT_SCHEDULE.equals(rule.getDocumentType()))
            throw new BaobabValidationException(REPORT_SENT.equals(rule.getTriggerType())
                    ? "Report sent is a trigger for Report Schedule rules; choose Report Schedule as the Document Type."
                    : "A Report Schedule rule uses the Report sent trigger.");
        if (rule.getEnabled() == null) rule.setEnabled(true);
        if (rule.getDays() == null) rule.setDays(0);
        if (rule.getDays() < 0) throw new BaobabValidationException("Days cannot be negative.");

        boolean dated = DAYS_BEFORE.equals(rule.getTriggerType()) || DAYS_AFTER.equals(rule.getTriggerType());
        if (VALUE_CHANGE.equals(rule.getTriggerType()) || dated) {
            if (rule.getField() == null) throw new BaobabValidationException("Field is required for " + rule.getTriggerType() + ".");
            BFieldDefinition field = field(definition, rule.getField());
            if (dated && field.fieldtype() != BFieldType.DATE && field.fieldtype() != BFieldType.DATETIME)
                throw new BaobabValidationException(rule.getField() + " is not a date field.");
        }
        for (List<Object> condition : conditions(rule))
            if (!STANDARD_FIELDS.contains(String.valueOf(condition.get(0)))) field(definition, String.valueOf(condition.get(0)));
        if (recipients(rule).isEmpty()) throw new BaobabValidationException("Add at least one recipient.");

        List<String> types = channelTypes(rule);
        for (String type : types)
            if (!channels.types().contains(type)) throw new BaobabValidationException("Unknown channel type " + type + ".");
        rule.setChannels(types);
        if (rule.getTemplate() != null && templates.getDocument(BaobabConstants.Resources.NOTIFICATION_TEMPLATE, rule.getTemplate()).isEmpty())
            throw new BaobabValidationException("No Notification Template named " + rule.getTemplate() + ".");
        if (rule.getTemplate() == null && blank(rule.getSubject()) && blank(rule.getBody()))
            throw new BaobabValidationException("Choose a template, or give a subject or body.");
    }

    @Override
    protected void afterSave(NotificationRule rule) {
        generation.incrementAndGet();
    }

    @Override
    protected void afterDelete(NotificationRule rule) {
        generation.incrementAndGet();
    }

    /** Conditions as {@code [field, operator, value]} entries, all of which must hold. */
    @SuppressWarnings("unchecked")
    public List<List<Object>> conditions(NotificationRule rule) {
        String text = trimmed(rule.getConditions());
        if (text == null) return List.of();
        Object parsed;
        try {
            parsed = json.read(text, Object.class);
        } catch (RuntimeException invalid) {
            throw new BaobabValidationException("Conditions must be JSON, such as [[\"status\", \"=\", \"Open\"]].");
        }
        if (!(parsed instanceof List<?> list)) throw new BaobabValidationException("Conditions must be a list of [field, operator, value].");
        List<List<Object>> conditions = new ArrayList<>();
        for (Object entry : list) {
            if (!(entry instanceof List<?> triple) || triple.size() != 3 || triple.get(0) == null
                    || !OPERATORS.contains(String.valueOf(triple.get(1))))
                throw new BaobabValidationException("Each condition is [field, operator, value]; operators are " + String.join(" ", OPERATORS) + ".");
            conditions.add((List<Object>) triple);
        }
        return conditions;
    }

    /** One recipient per line: {@code owner}, {@code field:assigned_to}, {@code role:Manager}, {@code user:}, {@code email:}, {@code phone:}. */
    public List<Recipient> recipients(NotificationRule rule) {
        List<Recipient> recipients = new ArrayList<>();
        if (rule.getRecipients() == null) return recipients;
        for (String raw : rule.getRecipients().split("[\\r\\n,;]+")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.equalsIgnoreCase(Recipient.OWNER)) {
                recipients.add(Recipient.owner());
                continue;
            }
            int colon = line.indexOf(':');
            String kind = colon < 0 ? Recipient.USER : line.substring(0, colon).trim().toLowerCase();
            String value = colon < 0 ? line : line.substring(colon + 1).trim();
            if (value.isEmpty() || !Set.of(Recipient.USER, Recipient.ROLE, Recipient.EMAIL, Recipient.PHONE, Recipient.FIELD).contains(kind))
                throw new BaobabValidationException("Recipient \"" + line + "\" is not understood. Use owner, user:, role:, field:, email: or phone:.");
            recipients.add(new Recipient(kind, value));
        }
        return recipients;
    }

    public List<String> channelTypes(NotificationRule rule) {
        List<String> types = new ArrayList<>();
        if (rule.getChannels() != null)
            for (String raw : rule.getChannels()) {
                String type = NotificationChannels.normalize(raw);
                if (!type.isEmpty() && !types.contains(type)) types.add(type);
            }
        return types.isEmpty() ? List.of(NotificationChannels.SYSTEM) : types;
    }

    private static BFieldDefinition field(BResourceDefinition definition, String fieldname) {
        return definition.fields().stream().filter(field -> field.fieldname().equals(fieldname)).findFirst()
                .orElseThrow(() -> new BaobabValidationException(definition.resourceName() + " has no field " + fieldname + "."));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimmed(String value) {
        return blank(value) ? null : value.trim();
    }
}
