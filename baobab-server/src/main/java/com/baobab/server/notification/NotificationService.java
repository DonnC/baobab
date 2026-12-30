package com.baobab.server.notification;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Notification;
import com.baobab.core.document.NotificationChannel;
import com.baobab.core.document.NotificationDelivery;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.notification.NotificationEvent;
import com.baobab.core.document.NotificationTemplate;
import java.util.Optional;
import com.baobab.core.notification.NotificationAddress;
import com.baobab.core.notification.NotificationOutcome;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.SimpleTemplate;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records notifications and their deliveries in the caller's transaction, then hands the deliveries to the
 * dispatcher after commit. Channels that are not configured, and people without an address for a channel, become
 * Failed or Skipped deliveries rather than errors, so a save that notifies never fails because email is not set up.
 */
@Service
public class NotificationService implements BaobabNotifications {

    private final NotificationDocumentService notifications;
    private final NotificationDeliveryService deliveries;
    private final NotificationChannelService channelRecords;
    private final NotificationChannels channels;
    private final NotificationRecipients recipients;
    private final NotificationDispatcher dispatcher;
    private final GenericDocumentService documents;
    private final BResourceRegistry registry;
    private final com.baobab.core.security.BaobabFieldPolicies fieldPolicies;
    private final NotificationTemplateService templates;
    private final NotificationEvents events;
    private final NotificationRenderer renderer;
    private final NotificationPreferenceService preferences;

    /** Senders whose templates see every non-secret field: app code, rules and the framework itself. */
    private static final java.util.Set<String> TRUSTED_SOURCES = java.util.Set.of("code", "rule", "system");

    public NotificationService(NotificationDocumentService notifications, NotificationDeliveryService deliveries,
                               NotificationChannelService channelRecords, NotificationChannels channels,
                               NotificationRecipients recipients, NotificationDispatcher dispatcher,
                               GenericDocumentService documents, BResourceRegistry registry,
                               com.baobab.core.security.BaobabFieldPolicies fieldPolicies,
                               NotificationTemplateService templates, NotificationEvents events, NotificationRenderer renderer,
                               NotificationPreferenceService preferences) {
        this.preferences = preferences;
        this.fieldPolicies = fieldPolicies;
        this.templates = templates;
        this.events = events;
        this.renderer = renderer;
        this.notifications = notifications;
        this.deliveries = deliveries;
        this.channelRecords = channelRecords;
        this.channels = channels;
        this.recipients = recipients;
        this.dispatcher = dispatcher;
        this.documents = documents;
        this.registry = registry;
    }

    @Override
    public String send(NotificationRequest request) {
        return send(request, null);
    }

    /**
     * Sends about a document the caller already holds, such as one being deleted, instead of loading it again.
     * The request's document type and name still identify it.
     */
    public String send(NotificationRequest request, BaobabDocument about) {
        // One change: the notification, its deliveries, staged people and the background job are all saved or none is,
        // so a failure leaves nothing Queued for ever. Joins the caller's change when there is one.
        if (transactions == null) return sendInChange(request, about);
        return transactions.execute(status -> sendInChange(request, about));
    }

    private String sendInChange(NotificationRequest request, BaobabDocument about) {
        Recorded recorded = record(request, about);
        // A scheduled notification waits for the sweeper; the rest go to the workers once the change commits.
        if (scheduled(request)) return recorded.notification().getName();
        String tenant = TenantContext.requireTenantId();
        if (TransactionSynchronizationManager.isActualTransactionActive() && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { dispatcher.submit(tenant, recorded.queued()); }
            });
        } else {
            dispatcher.submit(tenant, recorded.queued());
        }
        return recorded.notification().getName();
    }

    @Override
    public NotificationOutcome sendNow(NotificationRequest request) {
        if (scheduled(request))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "sendNow() sends immediately; use send() for a scheduled notification.");
        // Any size: the first part is sent here and waited for; a large audience's rest is written in the
        // background, and the outcome says Queued with how many are still waiting.
        Recorded recorded = transactions == null ? record(request, null) : transactions.execute(status -> record(request, null));
        for (String delivery : recorded.queued()) dispatcher.dispatch(delivery);
        return outcome(recorded.notification().getName());
    }

    /**
     * The notification's status and up to {@value #OUTCOME_DELIVERIES} of its deliveries. The status covers every
     * delivery (counted in the database); the list is for showing, so a large audience's list is the first ones.
     */
    public NotificationOutcome outcome(String notificationName) {
        Notification notification = notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notificationName)
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                        "No notification " + notificationName + "."));
        List<NotificationOutcome.Delivery> items = new ArrayList<>();
        for (NotificationDelivery delivery : deliveries.getList(BaobabConstants.Resources.NOTIFICATION_DELIVERY,
                List.of(new FilterCriterion("notification", SqlFilterOperator.EQ, notification.getId())), OUTCOME_DELIVERIES, 0)) {
            items.add(new NotificationOutcome.Delivery(delivery.getName(), delivery.getChannelType(), delivery.getRecipient(),
                    delivery.getAddress(), delivery.getStatus(), delivery.getLastError()));
        }
        long total = dispatcher.deliveryCounts(notification.getId()).values().stream().mapToLong(Long::longValue).sum();
        Map<String, Object> data = notification.getDataJson() == null ? Map.of() : BaobabJsonUtils.toMap(notification.getDataJson());
        // People still to be written: the audience less the people written so far, whatever channels each one has.
        long waiting = Boolean.TRUE.equals(data.get(NotificationDispatcher.AUDIENCE_PENDING)) && data.get(AUDIENCE_SIZE) instanceof Number size
                ? Math.max(0, size.longValue() - dispatcher.peopleWritten(notification.getId())) : 0;
        return new NotificationOutcome(notification.getName(), notification.getStatus(), items, total, waiting);
    }

    public static final int OUTCOME_DELIVERIES = 1000;

    private record Target(String type, BaobabNotificationChannel channel, NotificationChannel account, String error) {
    }

    private record Recorded(Notification notification, List<String> queued) {
    }

    private static boolean scheduled(NotificationRequest request) {
        return request.sendAt() != null && request.sendAt().isAfter(Instant.now());
    }

    private com.baobab.core.security.BaobabSecurityService security;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSecurity(com.baobab.core.security.BaobabSecurityService security) {
        this.security = security;
    }

    /**
     * Notes who sent a notification that attaches its record's printout, when they may share the record, so outside
     * addresses get the printout as that person sees it. A value a caller gave is never kept; the system never counts.
     */
    private void printoutBy(Notification notification, NotificationRequest request) {
        Map<String, Object> data = request.data();
        if (!data.containsKey(com.baobab.core.notification.ChannelAttachment.PRINTOUT)
                && !data.containsKey(com.baobab.core.notification.ChannelAttachment.PRINTOUT_BY)
                && !data.containsKey(com.baobab.core.notification.ChannelAttachment.PRINTOUT_AS)) return;
        Map<String, Object> kept = new java.util.LinkedHashMap<>(data);
        kept.remove(com.baobab.core.notification.ChannelAttachment.PRINTOUT_BY);
        // Printing as the workspace comes only from the request's own flag, which REST never sets; never from data.
        kept.remove(com.baobab.core.notification.ChannelAttachment.PRINTOUT_AS);
        if (request.printoutAsWorkspace() && kept.containsKey(com.baobab.core.notification.ChannelAttachment.PRINTOUT)) {
            kept.put(com.baobab.core.notification.ChannelAttachment.PRINTOUT_AS, com.baobab.core.notification.ChannelAttachment.WORKSPACE);
            notification.setDataJson(BaobabJsonUtils.toJson(kept));
            return;
        }
        String type = request.referenceType();
        com.baobab.core.security.TenantExecution caller = TenantContext.current().orElse(null);
        if (kept.containsKey(com.baobab.core.notification.ChannelAttachment.PRINTOUT) && type != null && caller != null
                && !caller.systemMode() && caller.userId() != null && security != null
                && registry.find(type).filter(com.baobab.core.metadata.BResourceDefinition::shareable).isPresent()
                && security.hasDocumentPermission(type, com.baobab.core.security.BaobabRecordAccess.SHARE)) {
            kept.put(com.baobab.core.notification.ChannelAttachment.PRINTOUT_BY, caller.userId());
        }
        notification.setDataJson(BaobabJsonUtils.toJson(kept));
    }

    private Recorded record(NotificationRequest request, BaobabDocument about) {
        if (request.event() == null && request.template() == null && !explicit(request))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "A notification needs an event, a template, a subject or a body.");
        if (request.template() != null && templates.named(request.template()).isEmpty())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "No enabled Notification Template named \"" + request.template() + "\".");
        if (!DeskLinks.allowed(request.actionUrl()))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "A link must be a path on this site, such as /desk/app/Task, or an http(s) address.");
        BaobabDocument document = about != null ? about : document(request);
        Map<String, Object> docValues = document == null ? Map.of() : visibleValues(document, !TRUSTED_SOURCES.contains(request.source()));
        Notification notification = newNotification(request, docValues);
        printoutBy(notification, request);
        if (duplicate(request)) {
            notification.setStatus(NotificationStatus.SUPPRESSED);
            return new Recorded(notifications.insert(BaobabConstants.Resources.NOTIFICATION, notification), List.of());
        }
        List<Target> targets = targets(request);
        boolean needsPeople = targets.stream().anyMatch(target -> target.channel() == null
                || target.channel().address() != NotificationAddress.NONE);
        if (needsPeople && request.recipients().isEmpty())
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "A notification needs recipients.");
        // Who it reaches, as database conditions plus the few addresses outside the workspace, counted before anyone is
        // loaded. The size only decides how it is written: with this change, or a page at a time in the background.
        // There is no cap on the audience; only one request's own list of names is limited (MAX_NAMED).
        if (request.recipients().size() > MAX_NAMED)
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                    "A notification names at most " + MAX_NAMED + " recipients, and this one names " + request.recipients().size()
                            + ". Name a role to reach more people.");
        NotificationRecipients.Audience audience = recipients.audienceOf(request.recipients(), document);
        long size = recipients.count(audience);
        // Named people who are not enabled users of this workspace reach nobody: counted, so the notification says so.
        long unmatched = audience.users().isEmpty() ? 0
                : audience.users().size() - recipients.countMembers(List.of(), audience.users());
        if (unmatched > 0) note(notification, UNMATCHED, unmatched);
        boolean large = size > inlineRecipients();
        List<ResolvedRecipient> people = large ? audience.outside() : recipients.everyone(audience);
        boolean everyTargetNeedsPeople = targets.stream().allMatch(target -> target.channel() == null
                || target.channel().address() != NotificationAddress.NONE);
        if (people.isEmpty() && everyTargetNeedsPeople && !large) {
            // Recipients that resolve to nobody, such as an empty assignee field: logged, nothing to send.
            notification.setStatus(NotificationStatus.SUPPRESSED);
            return new Recorded(notifications.insert(BaobabConstants.Resources.NOTIFICATION, notification), List.of());
        }
        if (large) markAudiencePending(notification, true, size);
        Notification saved = notifications.insert(BaobabConstants.Resources.NOTIFICATION, notification);
        Delivered delivered = deliver(saved, request, targets, people, docValues, true);
        if (large) audienceBatch(saved, request, audience, sender(request));
        if (delivered.queued().isEmpty() && !large) {
            int created = delivered.created();
            int muted = delivered.muted();
            saved.setStatus(created == 0 ? NotificationStatus.SENT
                    : muted == created ? NotificationStatus.SUPPRESSED : NotificationStatus.FAILED);
            saved = notifications.save(saved);
        }
        return new Recorded(saved, delivered.queued());
    }

    private record Delivered(List<String> queued, int created, int muted) {
    }

    /**
     * Writes the deliveries for these people on each target, and once for targets that need no person (a webhook)
     * when {@code addressless}. Mutes are read for the whole page in one go.
     */
    private Delivered deliver(Notification saved, NotificationRequest request, List<Target> targets, List<ResolvedRecipient> people,
                              Map<String, Object> docValues, boolean addressless) {
        return deliver(saved, request, targets, people, docValues, addressless, java.util.Set.of());
    }

    /**
     * As above, leaving out the people in {@code written} ("channel type|recipient"), whose deliveries a page that ran
     * before already wrote, so a page run again after a stop or a failure writes nobody twice.
     */
    private Delivered deliver(Notification saved, NotificationRequest request, List<Target> targets, List<ResolvedRecipient> people,
                              Map<String, Object> docValues, boolean addressless, java.util.Set<String> written) {
        List<String> queued = new ArrayList<>();
        int created = 0;
        int muted = 0;
        // A pop-up shows the formatted message, even on the in-app channel, which otherwise keeps plain text.
        boolean popUp = request.data() != null && com.baobab.core.notification.NotificationBuilder.DIALOG.equals(
                request.data().get(com.baobab.core.notification.NotificationBuilder.DISPLAY));
        boolean mandatory = request.mandatory() || (request.event() != null
                && events.find(request.event()).map(com.baobab.core.notification.NotificationEvent::mandatory).orElse(false));
        Map<String, java.util.Set<NotificationPreferenceService.Muted>> mutes = new java.util.HashMap<>(preferences.mutedFor(
                people.stream().map(ResolvedRecipient::user).filter(java.util.Objects::nonNull).toList()));
        for (Target target : targets) {
            if (target.error() != null) {
                // Written once, with the notification, not again for each page of a large audience.
                if (!addressless) continue;
                insertDelivery(saved, target, null, null, null, null, NotificationStatus.FAILED, target.error());
                created++;
                continue;
            }
            if (target.channel().address() == NotificationAddress.NONE && !addressless) continue;
            List<ResolvedRecipient> reached = target.channel().address() == NotificationAddress.NONE
                    ? java.util.Collections.singletonList(null) : people;
            Content content = content(request, target.type());
            for (ResolvedRecipient person : reached) {
                if (person != null && written.contains(target.type() + "|" + recipientKey(person))) continue;
                String address = address(target.channel().address(), person, target.account());
                Map<String, Object> context = context(request, docValues, person);
                String subject;
                String body;
                String text;
                try {
                    subject = renderer.render(content.engine(), content.subject(), context, false);
                    body = renderer.render(content.engine(), content.body(), context, true);
                    text = !blank(content.text()) ? renderer.render(content.engine(), content.text(), context, false)
                            : !blank(body) ? SimpleTemplate.plainText(body) : subject;
                } catch (BaobabNotificationException broken) {
                    // A broken template fails its deliveries, never the change that sent them.
                    insertDelivery(saved, target, person, address, null, null, NotificationStatus.FAILED, broken.getMessage());
                    created++;
                    continue;
                }
                if (!mandatory && person != null && person.user() != null && NotificationPreferenceService.mutes(
                        mutes.computeIfAbsent(person.user(), preferences::muted), request.event(), target.type())) {
                    insertDelivery(saved, target, person, address, subject, null, NotificationStatus.SKIPPED, "Muted by the recipient.");
                    muted++;
                } else if (address == null) {
                    insertDelivery(saved, target, person, null, subject, null, NotificationStatus.SKIPPED, missing(target.channel().address()));
                } else {
                    queued.add(insertDelivery(saved, target, person, address, subject,
                            new String[]{target.channel().html() || popUp ? body : null, text}, NotificationStatus.QUEUED, null).getName());
                }
                created++;
            }
        }
        return new Delivered(queued, created, muted);
    }

    /** People above this many are reached by a batch rather than in the sending change. */
    private int inlineRecipients() {
        return properties == null ? 100 : properties.getInlineRecipients();
    }

    private BaobabNotificationProperties properties;
    private com.baobab.core.batch.BaobabBatches batches;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLargeAudiences(BaobabNotificationProperties properties, @org.springframework.context.annotation.Lazy com.baobab.core.batch.BaobabBatches batches) {
        this.properties = properties;
        this.batches = batches;
    }

    /** Most recipients one request may name: input, like ids in a call. A role reaches any number of people. */
    public static final int MAX_NAMED = 1000;
    static final String AUDIENCE_SIZE = "audience_size";

    private static void markAudiencePending(Notification notification, boolean pending, long size) {
        Map<String, Object> data = new java.util.LinkedHashMap<>(notification.getDataJson() == null ? Map.of() : BaobabJsonUtils.toMap(notification.getDataJson()));
        if (pending) {
            data.put(NotificationDispatcher.AUDIENCE_PENDING, true);
            data.put(AUDIENCE_SIZE, size);
        } else {
            data.remove(NotificationDispatcher.AUDIENCE_PENDING);
        }
        notification.setDataJson(BaobabJsonUtils.toJson(data));
    }

    /**
     * Starts the batch that writes the audience's workspace users, a page at a time after this commits. The people
     * outside the workspace were written here. The stored request leaves out its recipients: the batch reads people
     * from the audience's conditions.
     */
    private void audienceBatch(Notification saved, NotificationRequest request, NotificationRecipients.Audience audience, String sender) {
        if (batches == null) throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "Large audiences need background jobs.");
        Map<String, Object> stored = new java.util.LinkedHashMap<>(BaobabJsonUtils.toMap(BaobabJsonUtils.toJson(request)));
        stored.remove("recipients");
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("notification", saved.getName());
        args.put("request", stored);
        args.put("roles", audience.roles().stream().map(String::valueOf).toList());
        // Named people wait in the database, in this change, however many there are; the job only says where.
        if (!audience.users().isEmpty()) {
            recipients.stage(saved.getName(), audience.users());
            args.put("staged", true);
        }
        // A person sending from REST or Desk: each page fills in the message with only what they may see.
        if (sender != null) args.put("sender", sender);
        batches.from(NotificationAudience.BEAN).asSystem()
                .queue(com.baobab.core.job.JobQueues.SHORT).label("Notification to many: " + saved.getName())
                .about(BaobabConstants.Resources.NOTIFICATION, saved.getName())
                .whenFailed("stopped")
                .run(NotificationAudience.BEAN, "deliver", args);
    }

    /**
     * One page of a large audience: these people's deliveries, written in one transaction and handed to the workers
     * once it commits. People whose deliveries a page that ran before already wrote are left out, so a page run again
     * after a stop or a failure writes nobody twice. The message is filled in as the sender may see the record.
     */
    int deliverPage(String notificationName, NotificationRequest request, List<ResolvedRecipient> people, String sender) {
        Notification saved = notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notificationName).orElse(null);
        if (saved == null || people.isEmpty()) return 0;
        Map<String, Object> docValues = pageValues(request, sender);
        Delivered delivered = transactions == null
                ? writePage(saved, request, people, docValues)
                : transactions.execute(status -> writePage(saved, request, people, docValues));
        // A scheduled notification's deliveries wait for the sweeper, as they do for a small audience.
        if (delivered != null && !scheduled(request)) dispatcher.submit(TenantContext.requireTenantId(), delivered.queued());
        return delivered == null ? 0 : delivered.created();
    }

    private Delivered writePage(Notification saved, NotificationRequest request, List<ResolvedRecipient> people, Map<String, Object> docValues) {
        java.util.Set<String> written = dispatcher.written(saved.getId(), people.stream().map(NotificationService::recipientKey).toList());
        return deliver(saved, request, targets(request), people, docValues, false, written);
    }

    /**
     * The record's values for a page: as the sender may see them when a person sent it, or every non-secret value for
     * app code, rules and the framework. A sender who can no longer open the record gets no record values.
     */
    private Map<String, Object> pageValues(NotificationRequest request, String sender) {
        if (sender == null || security == null) {
            BaobabDocument document = document(request);
            return document == null ? Map.of() : visibleValues(document, !TRUSTED_SOURCES.contains(request.source()));
        }
        try {
            return security.callAsUser(TenantContext.requireTenantId(), sender, () -> {
                BaobabDocument document = document(request);
                return document == null ? Map.of() : visibleValues(document, true);
            });
        } catch (com.baobab.core.exception.BaobabException cannotOpen) {
            return Map.of();
        }
    }

    /** The person sending, for requests from REST and Desk; null for app code, rules and the framework. */
    private static String sender(NotificationRequest request) {
        if (TRUSTED_SOURCES.contains(request.source())) return null;
        return TenantContext.current().filter(execution -> !execution.systemMode()).map(execution -> execution.userId()).orElse(null);
    }

    /** How a delivery names its recipient: the user, else the email, else the phone. */
    static String recipientKey(ResolvedRecipient person) {
        return person.user() != null ? person.user() : person.email() != null ? person.email() : person.phone();
    }

    /** How many people a notification has deliveries for. */
    long peopleWritten(String notificationName) {
        return notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notificationName)
                .map(saved -> dispatcher.peopleWritten(saved.getId())).orElse(0L);
    }

    /** The large audience is written: the notification's status can now settle. */
    void audienceWritten(String notificationName) {
        recipients.unstage(notificationName);
        notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notificationName).ifPresent(saved -> {
            markAudiencePending(saved, false, 0);
            Notification stored = notifications.save(saved);
            dispatcher.settle(stored);
        });
    }

    /**
     * Writing a large audience gave up after its last try: the notification settles on what was written (Partly sent or
     * Failed) and says how many people were not reached and why. Retrying its background job carries on from there.
     */
    void audienceFailed(String notificationName, long reached, String reason) {
        notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notificationName).ifPresent(saved -> {
            Map<String, Object> data = saved.getDataJson() == null ? Map.of() : BaobabJsonUtils.toMap(saved.getDataJson());
            long size = data.get(AUDIENCE_SIZE) instanceof Number number ? number.longValue() : 0;
            markAudiencePending(saved, false, 0);
            note(saved, NOT_REACHED, Math.max(0, size - reached));
            note(saved, NOT_REACHED_BECAUSE, shortReason(reason));
            Notification stored = notifications.save(saved);
            dispatcher.settle(stored);
        });
    }

    /**
     * What a person reading the notification is told: never SQL or a database's own message, which the server log
     * keeps. A short plain message from the framework is kept as it is.
     */
    static String shortReason(String reason) {
        if (reason == null || reason.isBlank()) return "Writing the deliveries stopped.";
        String lower = reason.toLowerCase(java.util.Locale.ROOT);
        boolean database = lower.contains("sql") || lower.contains("select ") || lower.contains("insert ") || lower.contains("update ")
                || lower.contains("jdbc") || lower.contains("connection") || lower.contains("statement") || lower.contains("terminating");
        if (database) {
            org.slf4j.LoggerFactory.getLogger(NotificationService.class).warn("A large notification stopped being written: {}", reason);
            return "A database error stopped writing the deliveries. The server log has the details.";
        }
        return truncate(reason, 200);
    }

    /** Kept on a notification: named people who are not enabled workspace users, so nobody was reached for them. */
    static final String UNMATCHED = "named_not_users";
    /** Kept on a notification whose large audience stopped being written: how many people it did not reach, and why. */
    static final String NOT_REACHED = NotificationDispatcher.NOT_REACHED_KEY;
    static final String NOT_REACHED_BECAUSE = "audience_not_reached_because";

    private static void note(Notification notification, String key, Object value) {
        Map<String, Object> data = new java.util.LinkedHashMap<>(notification.getDataJson() == null ? Map.of() : BaobabJsonUtils.toMap(notification.getDataJson()));
        data.put(key, value);
        notification.setDataJson(BaobabJsonUtils.toJson(data));
    }

    private org.springframework.transaction.support.TransactionTemplate transactions;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPageWriting(org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.transactions = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    private Notification newNotification(NotificationRequest request, Map<String, Object> docValues) {
        Notification notification = new Notification();
        notification.setResourceType(BaobabConstants.Resources.NOTIFICATION);
        notification.setEvent(request.event());
        Content content = content(request, null);
        String subject;
        try {
            // The log shows the subject with document and data values filled in; recipients may differ per delivery.
            subject = renderer.render(content.engine(), content.subject(), context(request, docValues, null), false);
        } catch (BaobabNotificationException broken) {
            subject = content.subject();
        }
        notification.setSubject(truncate(subject, 240));
        notification.setBody(content.body());
        List<String> types = new ArrayList<>(request.channels().stream().map(NotificationChannels::normalize).distinct().toList());
        if (request.via() != null) types.add(request.via());
        notification.setChannels(String.join(", ", types.isEmpty() ? List.of(NotificationChannels.SYSTEM) : types));
        List<Map<String, String>> who = new ArrayList<>();
        for (Recipient recipient : request.recipients()) {
            Map<String, String> entry = new LinkedHashMap<>();
            entry.put("kind", recipient.kind());
            if (recipient.value() != null) entry.put("value", recipient.value());
            who.add(entry);
        }
        notification.setRecipients(BaobabJsonUtils.toJson(who));
        notification.setDataJson(request.data().isEmpty() ? null : BaobabJsonUtils.toJson(request.data()));
        notification.setActionUrl(actionUrl(request));
        notification.setReferenceType(request.referenceType());
        notification.setReferenceName(request.referenceName());
        notification.setPriority(request.priority().value());
        notification.setDedupeKey(blank(request.dedupeKey()) ? null : request.dedupeKey().trim());
        notification.setStatus(NotificationStatus.QUEUED);
        notification.setSource(request.source());
        if (scheduled(request)) notification.setSendAt(request.sendAt());
        return notification;
    }

    private boolean duplicate(NotificationRequest request) {
        if (blank(request.dedupeKey())) return false;
        Instant since = Instant.now().minus(request.dedupeWindow());
        return notifications.getList(BaobabConstants.Resources.NOTIFICATION, List.of(
                new FilterCriterion("dedupe_key", SqlFilterOperator.EQ, request.dedupeKey().trim()),
                new FilterCriterion("created_at", SqlFilterOperator.GTE, since),
                new FilterCriterion("status", SqlFilterOperator.NE, NotificationStatus.SUPPRESSED)), 1, 0).size() > 0;
    }

    private List<Target> targets(NotificationRequest request) {
        List<Target> targets = new ArrayList<>();
        if (request.via() != null) {
            NotificationChannel account = channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, request.via().trim())
                    .orElse(null);
            if (account == null || !Boolean.TRUE.equals(account.getEnabled())) {
                targets.add(new Target(request.via(), null, null, "No enabled Notification Channel named \"" + request.via() + "\"."));
            } else {
                targets.add(target(account.getChannelType(), account));
            }
        }
        List<String> types = !request.channels().isEmpty() || request.via() != null ? request.channels()
                : events.find(request.event()).map(NotificationEvent::channels).filter(list -> !list.isEmpty())
                        .orElse(List.of(NotificationChannels.SYSTEM));
        for (String raw : new java.util.LinkedHashSet<>(types)) {
            String type = NotificationChannels.normalize(raw);
            if (type.isEmpty()) continue;
            if (NotificationChannels.SYSTEM.equals(type)) {
                targets.add(target(type, null));
                continue;
            }
            NotificationChannel account = channelRecords.forType(type).orElse(null);
            targets.add(account == null
                    ? new Target(type, channels.find(type, null).orElse(null), null,
                            "No enabled " + type + " channel. Add one under Notification Channels, or mark one as the default.")
                    : target(type, account));
        }
        return targets;
    }

    private Target target(String type, NotificationChannel account) {
        try {
            return new Target(type, channels.require(type, account == null ? null : account.getProvider()), account, null);
        } catch (BaobabNotificationException missing) {
            return new Target(type, null, account, missing.getMessage());
        }
    }

    private NotificationDelivery insertDelivery(Notification notification, Target target, ResolvedRecipient person, String address,
                                                String subject, String[] bodies, String status, String error) {
        NotificationDelivery delivery = new NotificationDelivery();
        delivery.setResourceType(BaobabConstants.Resources.NOTIFICATION_DELIVERY);
        delivery.setNotification(notification.getId().toString());
        delivery.setChannelType(target.type());
        delivery.setChannel(target.account() == null ? null : target.account().getName());
        delivery.setRecipient(person == null ? null : recipientKey(person));
        delivery.setAddress(address);
        delivery.setSubject(truncate(subject, 240));
        if (bodies != null) {
            delivery.setBody(bodies[0]);
            delivery.setTextBody(bodies[1]);
        }
        delivery.setStatus(status);
        delivery.setAttempts(0);
        delivery.setNextAttemptAt(!NotificationStatus.QUEUED.equals(status) ? null
                : notification.getSendAt() != null ? notification.getSendAt() : Instant.now());
        if (error != null) delivery.setLastError(error);
        return deliveries.insert(BaobabConstants.Resources.NOTIFICATION_DELIVERY, delivery);
    }

    private static String address(NotificationAddress kind, ResolvedRecipient person, NotificationChannel account) {
        return switch (kind) {
            case USER -> person == null ? null : person.user();
            case EMAIL -> person == null ? null : person.email();
            case PHONE -> person == null ? null : person.phone();
            case NONE -> account == null ? "-" : account.getName();
        };
    }

    private static String missing(NotificationAddress kind) {
        return switch (kind) {
            case USER -> "In-app notifications reach workspace users only.";
            case EMAIL -> "No email address.";
            case PHONE -> "No phone number.";
            case NONE -> "No destination.";
        };
    }

    private BaobabDocument document(NotificationRequest request) {
        if (blank(request.referenceType()) || blank(request.referenceName())) return null;
        return documents.getDocument(request.referenceType(), request.referenceName())
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST,
                        request.referenceType() + " " + request.referenceName() + " was not found."));
    }

    /** The document's values for templates, without Secret fields; for a person sending, only what they may read. */
    private Map<String, Object> visibleValues(BaobabDocument document, boolean forSender) {
        Map<String, Object> stored = documents.toDocumentMap(document.getResourceType(), document);
        // A person sending from REST or Desk sees in templates only what they may read on the document.
        Map<String, Object> values = new HashMap<>(forSender ? fieldPolicies.beforeResponse(document.getResourceType(), stored) : stored);
        registry.find(document.getResourceType()).ifPresent(definition -> {
            for (BFieldDefinition field : definition.fields())
                if (field.fieldtype() == BFieldType.SECRET) values.remove(field.fieldname());
        });
        return values;
    }

    private static Map<String, Object> context(NotificationRequest request, Map<String, Object> doc, ResolvedRecipient person) {
        Map<String, Object> context = new HashMap<>();
        context.put("doc", doc);
        context.put("data", request.data());
        context.put("event", request.event());
        // The Desk path the notification opens, as HTTP gateways also receive it.
        context.put("link", java.util.Objects.toString(actionUrl(request), ""));
        Map<String, Object> recipient = new HashMap<>();
        if (person != null) {
            recipient.put("user", person.user());
            recipient.put("email", person.email());
            recipient.put("phone", person.phone());
            recipient.put("full_name", person.fullName() != null ? person.fullName() : person.email() != null ? person.email() : person.phone());
        }
        context.put("recipient", recipient);
        return context;
    }

    /** The wording for one channel type, before it is filled in for each recipient. */
    private record Content(String engine, String subject, String body, String text) {
    }

    private static boolean explicit(NotificationRequest request) {
        return !blank(request.subject()) || !blank(request.body()) || !blank(request.text());
    }

    /**
     * Wording in order of precedence: the template the sender names; the subject and body the sender gives; the
     * event's template for this channel type, then for every channel; the event's declared defaults.
     */
    private Content content(NotificationRequest request, String channelType) {
        if (request.template() != null) {
            NotificationTemplate template = templates.named(request.template()).orElseThrow();
            return of(template);
        }
        if (explicit(request)) return new Content(NotificationRenderer.SIMPLE, request.subject(), request.body(), request.text());
        Optional<NotificationTemplate> template = templates.forEvent(request.event(), channelType);
        if (template.isPresent()) return of(template.get());
        return events.find(request.event())
                .map(event -> new Content(NotificationRenderer.SIMPLE, blank(event.subject()) ? event.label() : event.subject(),
                        event.body(), event.text()))
                .orElse(new Content(NotificationRenderer.SIMPLE, request.event(), null, null));
    }

    private static Content of(NotificationTemplate template) {
        return new Content(template.getEngine(), template.getSubject(), template.getBody(), template.getTextBody());
    }

    private static String actionUrl(NotificationRequest request) {
        if (!blank(request.actionUrl())) return request.actionUrl().trim();
        if (!blank(request.referenceType()) && !blank(request.referenceName()))
            return DeskLinks.document(request.referenceType(), request.referenceName());
        return null;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
