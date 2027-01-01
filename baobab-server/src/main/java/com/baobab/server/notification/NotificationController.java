package com.baobab.server.notification;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.NotificationChannel;
import com.baobab.core.document.NotificationRule;
import com.baobab.core.document.UserNotification;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.notification.NotificationEvent;
import com.baobab.core.notification.NotificationPriority;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SimpleTemplate;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.sharing.People;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sending notifications and reading your own inbox. Sending needs the {@code send} action on Notification, and
 * {@code send_external} for any channel other than in-app or for raw email addresses and phone numbers. A notification
 * about a document needs read access to it, and its {@code {{ doc.* }}} values are the ones the sender may see.
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private static final int MAX_INBOX_PAGE = 100;
    static final int BANNERS_SHOWN = 3;
    /** Pop-ups shown one after another when Desk opens; the rest wait for the next time. */
    static final int DIALOGS_SHOWN = 3;
    /** How long Remind me later puts a pop-up off. */
    static final Duration REMIND_LATER = Duration.ofHours(4);
    private static final String ROLE_PREFIX = Recipient.ROLE + ":";

    private final NotificationService notifications;
    private final NotificationDispatcher dispatcher;
    private final UserNotificationService inbox;
    private final NotificationChannelService channelRecords;
    private final NotificationChannels channels;
    private final NotificationRateLimiter rateLimiter;
    private final BaobabSecurityService security;
    private final NotificationEvents events;
    private final BResourceRegistry registry;
    private final NotificationPreferenceService preferences;
    private final NotificationRuleService rules;
    private final People people;

    public NotificationController(NotificationService notifications, NotificationDispatcher dispatcher, UserNotificationService inbox,
                                  NotificationChannelService channelRecords, NotificationChannels channels,
                                  NotificationRateLimiter rateLimiter, BaobabSecurityService security,
                                  NotificationEvents events, BResourceRegistry registry,
                                  NotificationPreferenceService preferences, NotificationRuleService rules, People people) {
        this.people = people;
        this.preferences = preferences;
        this.rules = rules;
        this.events = events;
        this.registry = registry;
        this.notifications = notifications;
        this.dispatcher = dispatcher;
        this.inbox = inbox;
        this.channelRecords = channelRecords;
        this.channels = channels;
        this.rateLimiter = rateLimiter;
        this.security = security;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> send(@RequestBody Map<String, Object> body) {
        NotificationRequest request = request(body);
        require(NotificationDocumentService.SEND, "send notifications");
        boolean external = request.via() != null || request.channels().stream().anyMatch(type -> !NotificationChannels.SYSTEM.equals(type))
                || request.recipients().stream().anyMatch(Recipient::external);
        if (external) require(NotificationDocumentService.SEND_EXTERNAL, "send email, SMS, webhook or other outside notifications");
        if (request.referenceType() != null && Baobab.get(request.referenceType(), request.referenceName()).isEmpty())
            throw new BaobabNotFoundException(request.referenceType(), request.referenceName());
        rateLimiter.acquire(TenantContext.requireTenantId(), currentUser());
        String name = notifications.send(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("notification", name));
    }

    /** Your in-app notifications, newest first, with the unread count. */
    @GetMapping("/inbox")
    public Map<String, Object> inbox(@RequestParam(defaultValue = "false") boolean unread,
                                     @RequestParam(defaultValue = "false") boolean announcements,
                                     @RequestParam(defaultValue = "30") int limit,
                                     @RequestParam(defaultValue = "0") int offset) {
        List<FilterCriterion> filters = new ArrayList<>(mine());
        if (unread) filters.add(new FilterCriterion("read", SqlFilterOperator.EQ, false));
        // Announcements only: the notices that showed, or still show, as banners.
        if (announcements) filters.add(new FilterCriterion("display", SqlFilterOperator.IN, List.of(
                NotificationBuilder.BANNER, NotificationBuilder.DIALOG)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (UserNotification item : inbox.getList(BaobabConstants.Resources.USER_NOTIFICATION, filters,
                ListOrder.descending("created_at"), Math.max(1, Math.min(limit, MAX_INBOX_PAGE)), Math.max(0, offset))) {
            items.add(view(item));
        }
        List<FilterCriterion> unreadFilters = new ArrayList<>(mine());
        unreadFilters.add(new FilterCriterion("read", SqlFilterOperator.EQ, false));
        long unreadCount = inbox.count(BaobabConstants.Resources.USER_NOTIFICATION, unreadFilters).orElse(0);
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", items);
        page.put("unread", unreadCount);
        return page;
    }

    /**
     * The banners to show at the top of your Desk: the newest {@value #BANNERS_SHOWN}, Warning (high priority) first,
     * and how many there are in all. Closing one marks it read; it stays in the bell.
     */
    @GetMapping("/banners")
    public Map<String, Object> banners() {
        List<FilterCriterion> filters = new ArrayList<>(mine());
        filters.add(new FilterCriterion("display", SqlFilterOperator.EQ, NotificationBuilder.BANNER));
        filters.add(new FilterCriterion("read", SqlFilterOperator.EQ, false));
        filters.add(new FilterCriterion("show_until", SqlFilterOperator.GT, Instant.now()));
        long count = inbox.count(BaobabConstants.Resources.USER_NOTIFICATION, filters).orElse(0);
        List<Map<String, Object>> items = new ArrayList<>();
        if (count > 0) {
            List<UserNotification> newest = inbox.getList(BaobabConstants.Resources.USER_NOTIFICATION, filters,
                    ListOrder.descending("created_at"), BANNERS_SHOWN * 4, 0);
            newest.stream()
                    .sorted(Comparator.comparing((UserNotification item) -> !"HIGH".equalsIgnoreCase(item.getPriority())))
                    .limit(BANNERS_SHOWN).forEach(item -> items.add(view(item)));
        }
        return Map.of("items", items, "count", count);
    }

    /**
     * The pop-ups to show when your Desk opens: up to {@value #DIALOGS_SHOWN}, Warning (high priority) first. A pop-up
     * shows until it is closed (read), or, when it needs acknowledgement, until it is acknowledged; Remind me later
     * puts it off. Reading it in the bell does not count as acknowledging it.
     */
    @GetMapping("/dialogs")
    public Map<String, Object> dialogs() {
        List<FilterCriterion> filters = new ArrayList<>(mine());
        filters.add(new FilterCriterion("display", SqlFilterOperator.EQ, NotificationBuilder.DIALOG));
        filters.add(new FilterCriterion("acknowledged_at", SqlFilterOperator.EQ, null));
        filters.add(new FilterCriterion("show_until", SqlFilterOperator.GT, Instant.now()));
        Instant now = Instant.now();
        List<Map<String, Object>> items = new ArrayList<>();
        // Bounded: the newest few are enough to choose from; older ones follow once these are dealt with.
        inbox.getList(BaobabConstants.Resources.USER_NOTIFICATION, filters, ListOrder.descending("created_at"), DIALOGS_SHOWN * 4, 0)
                .stream()
                .filter(item -> Boolean.TRUE.equals(item.getNeedsAcknowledgement()) || !Boolean.TRUE.equals(item.getRead()))
                .filter(item -> item.getRemindAt() == null || !item.getRemindAt().isAfter(now))
                .sorted(Comparator.comparing((UserNotification item) -> !"HIGH".equalsIgnoreCase(item.getPriority())))
                .limit(DIALOGS_SHOWN).forEach(item -> items.add(view(item)));
        return Map.of("items", items);
    }

    /** Puts a pop-up off until your next sign-in, or for {@link #REMIND_LATER}; it stays in the bell. */
    @PostMapping("/inbox/{name}/remind-later")
    public Map<String, Object> remindLater(@PathVariable String name) {
        UserNotification item = dialog(name);
        item.setRemindAt(Instant.now().plus(REMIND_LATER));
        return view(inbox.save(item));
    }

    /**
     * Confirms you have read a pop-up that needs it. Kept on your copy with the time, and saved as a normal record
     * change, so an app can react with a {@code UserNotification} after-save hook.
     */
    @PostMapping("/inbox/{name}/acknowledge")
    public Map<String, Object> acknowledge(@PathVariable String name) {
        UserNotification item = dialog(name);
        if (!Boolean.TRUE.equals(item.getNeedsAcknowledgement()))
            throw new BaobabValidationException("This notice does not need acknowledging; close it instead.");
        if (item.getAcknowledgedAt() == null) {
            Instant now = Instant.now();
            item.setAcknowledgedAt(now);
            item.setRead(true);
            if (item.getReadAt() == null) item.setReadAt(now);
            item = inbox.save(item);
        }
        return view(item);
    }

    @PostMapping("/inbox/{name}/read")
    public Map<String, Object> markRead(@PathVariable String name) {
        UserNotification item = own(name);
        if (!Boolean.TRUE.equals(item.getRead())) {
            item.setRead(true);
            item.setReadAt(Instant.now());
            item = inbox.save(item);
        }
        return view(item);
    }

    @PostMapping("/inbox/read-all")
    public Map<String, Object> markAllRead() {
        List<FilterCriterion> filters = new ArrayList<>(mine());
        filters.add(new FilterCriterion("read", SqlFilterOperator.EQ, false));
        // Every unread notice, a page at a time, however many there are.
        Instant now = Instant.now();
        long changed = BaobabPages.each(
                (where, order, size) -> inbox.getList(BaobabConstants.Resources.USER_NOTIFICATION, where, order, size, 0), filters, BaobabPages.defaultSize(),
                page -> page.forEach(item -> {
                    item.setRead(true);
                    item.setReadAt(now);
                    inbox.save(item);
                }));
        return Map.of("marked", changed);
    }

    /** Removes the item from your inbox; it stays in the notification log. */
    @PostMapping("/inbox/{name}/dismiss")
    public ResponseEntity<Void> dismiss(@PathVariable String name) {
        UserNotification item = own(name);
        item.setDismissed(true);
        if (!Boolean.TRUE.equals(item.getRead())) {
            item.setRead(true);
            item.setReadAt(Instant.now());
        }
        inbox.save(item);
        return ResponseEntity.noContent().build();
    }

    /** What you can mute, and what you have muted. Mandatory events are listed but cannot be muted. */
    @GetMapping("/preferences")
    public Map<String, Object> preferences() {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("events", mutableEvents().values());
        List<String> types = new ArrayList<>(channels.personalTypes());
        if (types.remove(NotificationChannels.SYSTEM)) types.add(0, NotificationChannels.SYSTEM);
        view.put("channel_types", types);
        view.put("channel_labels", channels.typeLabels());
        view.put("muted", preferences.muted(currentUser()).stream()
                .map(pair -> Map.of("event", pair.event(), "channel_type", pair.channelType())).toList());
        return view;
    }

    /**
     * Replaces what you have muted: {@code {"muted": [{"event": "task.assigned", "channel_type": "email"}]}}. A blank
     * event means every event, a blank channel type every channel.
     */
    @PutMapping("/preferences")
    public Map<String, Object> savePreferences(@RequestBody Map<String, Object> body) {
        String user = currentUser();
        if (user.isBlank() || !user.contains("@"))
            throw new BaobabPermissionDeniedException("Only a signed-in person has notification preferences.");
        if (!(body.get("muted") instanceof List<?> list))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "muted must be a list.");
        if (list.size() > 200)
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "Too many muted entries.");
        Map<String, Map<String, Object>> known = mutableEvents();
        Set<NotificationPreferenceService.Muted> wanted = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> entry))
                throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                        "Each muted entry needs an event and a channel_type; leave one blank for all.");
            NotificationPreferenceService.Muted pair = new NotificationPreferenceService.Muted(
                    text(entry.get("event")), text(entry.get("channel_type")));
            if (pair.event().isEmpty() && pair.channelType().isEmpty())
                throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                        "Name an event, a channel type or both.");
            if (!pair.channelType().isEmpty() && !channels.personalTypes().contains(pair.channelType()))
                throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                        "No channel type \"" + pair.channelType() + "\".");
            if (!pair.event().isEmpty()) {
                Map<String, Object> event = known.get(pair.event());
                if (event == null)
                    throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                            "No event \"" + pair.event() + "\".");
                if (Boolean.TRUE.equals(event.get("mandatory")))
                    throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                            event.get("label") + " cannot be muted.");
            }
            wanted.add(pair);
        }
        preferences.replace(user, wanted);
        return preferences();
    }

    /** Declared events and enabled rules, by name. */
    private Map<String, Map<String, Object>> mutableEvents() {
        Map<String, Map<String, Object>> known = new LinkedHashMap<>();
        for (NotificationEvent event : events.all()) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("name", event.name());
            view.put("label", event.label());
            view.put("mandatory", event.mandatory());
            known.put(event.name(), view);
        }
        for (NotificationRule rule : BaobabPages.all(
                (where, order, size) -> rules.getList(BaobabConstants.Resources.NOTIFICATION_RULE, where, order, size, 0),
                List.of(new FilterCriterion("enabled", SqlFilterOperator.EQ, true)))) {
            String name = "rule:" + rule.getRuleName();
            known.put(name, new LinkedHashMap<>(Map.of("name", name, "label", rule.getRuleName(), "mandatory", false)));
        }
        return known;
    }

    /** Sends a test through a Notification Channel. Needs write access to Notification Channels. */
    @PostMapping("/channels/{name}/test")
    public Map<String, Object> test(@PathVariable String name, @RequestBody(required = false) Map<String, Object> body) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION_CHANNEL, "WRITE"))
            throw new BaobabPermissionDeniedException("You need write access to Notification Channels to test them.");
        NotificationChannel account = channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, name)
                .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.NOTIFICATION_CHANNEL, name));
        String to = body == null || body.get("to") == null ? currentUser() : body.get("to").toString().trim();
        try {
            DeliveryResult result = channels.require(account.getChannelType(), account.getProvider())
                    .test(channelRecords.settings(account), to);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("sent", true);
            answer.put("provider_message_id", result == null ? null : result.providerMessageId());
            return answer;
        } catch (BaobabNotificationException refused) {
            throw refused;
        } catch (Exception failed) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED,
                    "The test was not sent: " + failed.getMessage(), failed);
        }
    }

    @PostMapping("/deliveries/{name}/retry")
    public Map<String, Object> retry(@PathVariable String name) {
        require(NotificationDocumentService.RETRY, "retry notifications");
        dispatcher.retry(name);
        return Map.of("delivery", name, "status", "Retrying");
    }

    /**
     * Choices for the notification setup forms: installed channel types with their providers, declared events, and the
     * document types a rule may watch.
     */
    @GetMapping("/options")
    public Map<String, Object> options() {
        List<Map<String, Object>> types = new ArrayList<>();
        // System (the Desk inbox) first, then by type.
        List<String> ordered = new ArrayList<>(channels.types());
        if (ordered.remove(NotificationChannels.SYSTEM)) ordered.add(0, NotificationChannels.SYSTEM);
        for (String type : ordered) {
            List<Map<String, Object>> providers = new ArrayList<>();
            for (BaobabNotificationChannel channel : channels.ofType(type)) {
                Map<String, Object> provider = new LinkedHashMap<>();
                provider.put("provider", channel.provider());
                provider.put("label", channel.label());
                provider.put("settings_example", channel.settingsExample());
                providers.add(provider);
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("type", type);
            view.put("label", channels.typeLabel(type));
            view.put("providers", providers);
            types.add(view);
        }
        List<Map<String, Object>> declared = new ArrayList<>();
        for (NotificationEvent event : events.all()) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("name", event.name());
            view.put("label", event.label());
            view.put("description", event.description());
            view.put("document_type", event.documentType());
            view.put("mandatory", event.mandatory());
            // What the event's own wording uses, so a template for it can show which values it can count on.
            LinkedHashSet<String> values = new LinkedHashSet<>();
            for (String part : Arrays.asList(event.subject(), event.body(), event.text()))
                values.addAll(SimpleTemplate.placeholders(part));
            view.put("values", List.copyOf(values));
            declared.add(view);
        }
        List<Map<String, Object>> documentTypes = registry.listAll().stream()
                .filter(definition -> !definition.resourceName().startsWith("Notification")
                        && !BaobabConstants.Resources.USER_NOTIFICATION.equals(definition.resourceName()))
                .filter(definition -> security.hasDocumentReadAccess(definition.resourceName()))
                .sorted(Comparator.comparing(definition -> definition.resourceLabel() == null
                        ? definition.resourceName() : definition.resourceLabel()))
                .map(definition -> Map.<String, Object>of("name", definition.resourceName(),
                        "label", definition.resourceLabel() == null ? definition.resourceName() : definition.resourceLabel()))
                .toList();
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("channel_types", types);
        options.put("events", declared);
        options.put("document_types", documentTypes);
        options.putAll(access());
        return options;
    }

    /** Whether the caller may send notifications, and to outside channels: what a form needs to offer Send. */
    @GetMapping("/access")
    public Map<String, Object> access() {
        return Map.of(
                "can_send", security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION, NotificationDocumentService.SEND),
                "can_send_external", security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION, NotificationDocumentService.SEND_EXTERNAL));
    }

    /**
     * People and roles to send to, for a field that searches as you type. Each {@code id} can be sent as a recipient:
     * an email, or {@code role:} and the role's name.
     */
    @GetMapping("/recipients")
    public Map<String, Object> recipients(@RequestParam(name = "q", required = false) String query, @RequestParam(defaultValue = "20") int limit) {
        require(NotificationDocumentService.SEND, "send notifications");
        int size = Math.max(1, Math.min(limit, 50));
        List<Map<String, String>> items = new ArrayList<>();
        for (BaobabDocument user : people.search(query, size))
            items.add(Map.of("id", People.email(user), "title", People.label(user), "description", People.email(user)));
        if (query == null || query.isBlank() || "everyone".startsWith(query.trim().toLowerCase()))
            items.add(Map.of("id", Recipient.EVERYONE, "title", "Everyone", "description", "Every enabled user of this workspace"));
        for (BaobabDocument role : people.roles(query, size)) {
            String name = String.valueOf(role.fieldValue("role_name"));
            items.add(Map.of("id", ROLE_PREFIX + name, "title", name, "description", "Role"));
        }
        return Map.of("items", items);
    }

    /** The installed channel types and their providers. */
    @GetMapping("/channel-types")
    public List<String> channelTypes() {
        return List.copyOf(channels.types());
    }

    private void require(String action, String what) {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.NOTIFICATION, action))
            throw new BaobabPermissionDeniedException("You do not have permission to " + what + ".");
    }

    private List<FilterCriterion> mine() {
        return List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, currentUser()),
                new FilterCriterion("dismissed", SqlFilterOperator.EQ, false));
    }

    private UserNotification own(String name) {
        return inbox.getDocument(BaobabConstants.Resources.USER_NOTIFICATION, name)
                .filter(item -> currentUser().equalsIgnoreCase(String.valueOf(item.getOwner())))
                .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.USER_NOTIFICATION, name));
    }

    private UserNotification dialog(String name) {
        UserNotification item = own(name);
        if (!NotificationBuilder.DIALOG.equals(item.getDisplay()))
            throw new BaobabValidationException("This notice is not a pop-up.");
        return item;
    }

    private static String currentUser() {
        return TenantContext.current().map(execution -> execution.userId()).orElse("");
    }

    private static Map<String, Object> view(UserNotification item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("name", item.getName());
        view.put("title", item.getTitle());
        view.put("message", item.getMessage());
        view.put("link", item.getActionUrl());
        view.put("document_type", item.getReferenceType());
        view.put("document", item.getReferenceName());
        view.put("category", item.getCategory());
        if (item.getDisplay() != null) {
            view.put("display", item.getDisplay());
            view.put("show_until", item.getShowUntil());
        }
        if (item.getActionLabel() != null) view.put("action_label", item.getActionLabel());
        if (item.getBody() != null) view.put("body", item.getBody());
        if (Boolean.TRUE.equals(item.getNeedsAcknowledgement())) {
            view.put("needs_acknowledgement", true);
            view.put("acknowledged_at", item.getAcknowledgedAt());
        }
        if (item.getRemindAt() != null) view.put("remind_at", item.getRemindAt());
        view.put("priority", item.getPriority());
        view.put("read", Boolean.TRUE.equals(item.getRead()));
        view.put("created_at", item.getCreatedAt());
        return view;
    }

    /** {@code role:Stock Manager}, or a user's email. */
    private static Recipient recipient(String text) {
        if (Recipient.EVERYONE.equalsIgnoreCase(text.trim())) return Recipient.everyone();
        return text.startsWith(ROLE_PREFIX) ? Recipient.role(text.substring(ROLE_PREFIX.length()).trim()) : Recipient.user(text);
    }

    @SuppressWarnings("unchecked")
    private static NotificationRequest request(Map<String, Object> body) {
        List<Recipient> recipients = new ArrayList<>();
        Object who = body.get("recipients");
        if (who instanceof List<?> list) {
            for (Object entry : list) {
                if (entry instanceof Map<?, ?> map) recipients.add(new Recipient(text(map.get("kind")), text(map.get("value"))));
                else if (entry != null) recipients.add(recipient(entry.toString().trim()));
            }
        }
        List<String> channelTypes = new ArrayList<>();
        if (body.get("channels") instanceof List<?> list) list.forEach(type -> channelTypes.add(String.valueOf(type)));
        String referenceType = text(body.get("document_type"));
        String referenceName = text(body.get("document"));
        NotificationPriority priority;
        try {
            priority = body.get("priority") == null ? NotificationPriority.NORMAL
                    : NotificationPriority.valueOf(body.get("priority").toString().trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "priority must be low, normal or high.");
        }
        Map<String, Object> data = body.get("data") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        if ((referenceType == null) != (referenceName == null))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "Give both document_type and document.");
        Instant sendAt;
        try {
            sendAt = text(body.get("send_at")) == null ? null : Instant.parse(text(body.get("send_at")));
        } catch (DateTimeParseException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "send_at must be an ISO-8601 time, such as 2026-12-11T08:00:00Z.");
        }
        return new NotificationRequest(text(body.get("event")), channelTypes, text(body.get("via")), recipients,
                text(body.get("subject")), text(body.get("body")), text(body.get("text")), text(body.get("link")),
                referenceType, referenceName, data, priority, text(body.get("key")), null, "rest", sendAt, text(body.get("template")),
                Boolean.TRUE.equals(body.get("mandatory")) || "true".equals(text(body.get("mandatory"))));
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString().trim();
    }
}
