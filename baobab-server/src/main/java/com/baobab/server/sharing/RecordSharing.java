package com.baobab.server.sharing;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.RecordShare;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabRecordSharing;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.RecordTitle;
import com.baobab.server.notification.Notices;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Gives one record to one user or role, and takes it back. Sharing needs the document type's Share action, and the
 * person sharing must reach the record themselves without a share, so access is never passed on or widened:
 * an Edit share needs their own right to change it.
 */
@Service
public class RecordSharing implements BaobabRecordSharing {
    private static final String SHARES = BaobabConstants.Resources.RECORD_SHARE;
    private static final int MAX_SHARES = 200;
    private static final int MAX_REASON = 250;

    private final GenericDocumentService documents;
    private final RecordShareService shares;
    private final AuthorizedDocumentWriter writer;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;
    private final BResourceRegistry registry;
    private final AuditRecorder audit;
    private final BaobabFieldPolicies policies;
    private final People people;
    private final Notices notices;
    private final com.baobab.server.files.FileReadAccess files;
    private final com.baobab.core.security.BaobabRelationRules relations;

    public RecordSharing(GenericDocumentService documents, RecordShareService shares, AuthorizedDocumentWriter writer, BaobabRecordAccess access,
            BaobabSecurityService security, BResourceRegistry registry, AuditRecorder audit, HookManager hooks,
            BaobabFieldPolicies policies, People people, Notices notices, com.baobab.server.files.FileReadAccess files,
            com.baobab.core.security.BaobabRelationRules relations) {
        this.files = files;
        this.relations = relations;
        this.documents = documents;
        this.shares = shares;
        this.writer = writer;
        this.access = access;
        this.security = security;
        this.registry = registry;
        this.audit = audit;
        this.policies = policies;
        this.people = people;
        this.notices = notices;
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, this::forget);
    }

    /** What the caller may do with one record. {@code direct} is false when only a share lets them open it. */
    /** What the person may do with one record; {@code submit}, {@code cancel} and {@code amend} only on final documents. */
    public record Access(boolean read, boolean write, boolean delete, boolean share, boolean direct,
                         boolean submit, boolean cancel, boolean amend) {
        public Access(boolean read, boolean write, boolean delete, boolean share, boolean direct) {
            this(read, write, delete, share, direct, false, false, false);
        }
    }

    /** {@code relation} and {@code relationLabel} are set for a relation (reviewer), empty for a plain share. */
    public record ShareView(String id, String recipientType, String recipient, String access, Instant expiresAt, boolean expired,
            String sharedBy, String reason, String relation, String relationLabel) {}

    public Access access(String type, String key) {
        BaobabDocument record = readable(type, key);
        if (isFile(type)) {
            boolean direct = files.directly(record.getId());
            return new Access(true, false, false, direct, direct);
        }
        boolean direct = security.hasDocumentPermission(type, BaobabRecordAccess.READ)
                && access.within(type, BaobabRecordAccess.DIRECT, record);
        var definition = registry.getRequired(type);
        boolean editable = !definition.readOnly();
        boolean steps = editable && definition.submittable();
        return new Access(true, editable && access.allows(type, BaobabRecordAccess.WRITE, record),
                editable && access.allows(type, "DELETE", record), direct && mayShare(type), direct,
                steps && record.isDraft() && access.allows(type, com.baobab.core.service.BaobabFinalDocuments.SUBMIT, record),
                steps && record.isSubmitted() && access.allows(type, com.baobab.core.service.BaobabFinalDocuments.CANCEL, record),
                steps && record.isCancelled() && access.allows(type, com.baobab.core.service.BaobabFinalDocuments.AMEND, record));
    }

    /** Everyone a record is shared with, ended shares included, for someone who may share it. */
    public List<ShareView> shares(String type, String key) {
        return of(type, shareable(type, key)).stream().map(this::view).toList();
    }

    /** Shares a record, or changes the recipient's existing share of it. */
    @Transactional
    public ShareView share(String type, String key, RecordGrant grant) {
        return view(grant(type, key, grant));
    }

    @Override
    @Transactional
    public RecordShare share(BaobabDocument record, RecordGrant grant) {
        return grant(typeOf(record), idOf(record), grant);
    }

    @Override
    public List<RecordShare> shares(BaobabDocument record) {
        return of(typeOf(record), shareable(typeOf(record), idOf(record)));
    }

    @Override
    @Transactional
    public boolean stopSharingWithUser(BaobabDocument record, String user) {
        return stop(record, RecordShare.USER, user);
    }

    @Override
    @Transactional
    public boolean stopSharingWithRole(BaobabDocument record, String role) {
        return stop(record, RecordShare.ROLE, role);
    }

    @Override
    public List<RecipientOption> recipients(BaobabDocument record, String query, int limit) {
        return recipients(typeOf(record), idOf(record), query, limit);
    }

    @Override
    @Transactional
    public boolean endRelation(BaobabDocument record, String userOrRole, String relation) {
        Optional<RecordShare> share = held(record, userOrRole, relation);
        share.ifPresent(this::end);
        return share.isPresent();
    }

    @Override
    @Transactional
    public RecordShare moveRelation(BaobabDocument record, String userOrRole, String from, String to) {
        RecordShare old = held(record, userOrRole, from)
                .orElseThrow(() -> new BaobabValidationException(userOrRole + " is not " + from + " of this record."));
        RecordGrant grant = new RecordGrant(old.getRecipientType(), old.getRecipientId(), old.getAccess(), old.getExpiresAt(), old.getReason(), to);
        RecordShare moved = grant(typeOf(record), idOf(record), grant);
        end(old);
        return moved;
    }

    @Override
    public java.util.Set<String> myRelations(BaobabDocument record) {
        return access.held(typeOf(record), record);
    }

    private Optional<RecordShare> held(BaobabDocument record, String userOrRole, String relation) {
        if (userOrRole == null || relation == null) return Optional.empty();
        String who = userOrRole.trim(), wanted = relation.trim().toLowerCase(java.util.Locale.ROOT);
        return shares(record).stream().filter(found -> wanted.equals(found.getRelation())
                && (found.getRecipientName().equalsIgnoreCase(who) || found.getRecipientId().equalsIgnoreCase(who))).findFirst();
    }

    private boolean stop(BaobabDocument record, String kind, String recipient) {
        // A plain share only: relations end with endRelation, so stopping a share never ends someone's part in the record.
        Optional<RecordShare> share = shares(record).stream().filter(found -> kind.equals(found.getRecipientType()) && recipient != null
                && found.getRelation() == null
                && (found.getRecipientName().equalsIgnoreCase(recipient.trim()) || found.getRecipientId().equalsIgnoreCase(recipient.trim()))).findFirst();
        share.ifPresent(this::end);
        return share.isPresent();
    }

    private String titleOf(BResourceDefinition definition, BaobabDocument record) {
        String type = definition.resourceName();
        return RecordTitle.of(definition, policies.beforeResponse(type, new LinkedHashMap<>(documents.toDocumentMap(type, record))));
    }

    private static String typeOf(BaobabDocument record) {
        return record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName();
    }

    private static String idOf(BaobabDocument record) {
        if (record.getId() == null) throw new BaobabValidationException("Save the record before sharing it.");
        return record.getId().toString();
    }

    private RecordShare grant(String type, String key, RecordGrant grant) {
        BaobabDocument record = shareable(type, key);
        if (grant == null) throw new BaobabValidationException("Choose who to share with.");
        String level = RecordShare.EDIT.equalsIgnoreCase(grant.access()) ? RecordShare.EDIT : RecordShare.READ;
        if (grant.access() != null && !grant.access().isBlank() && !level.equalsIgnoreCase(grant.access().trim()))
            throw new BaobabValidationException("Access must be Read or Edit.");
        if (RecordShare.EDIT.equals(level) && isFile(type))
            throw new BaobabValidationException("A file is shared to read only.");
        if (RecordShare.EDIT.equals(level) && !security.hasDocumentPermission(type, BaobabRecordAccess.WRITE))
            throw new BaobabPermissionDeniedException("You can share this to read only, because you cannot change it yourself.");
        if (grant.expiresAt() != null && !grant.expiresAt().isAfter(Instant.now()))
            throw new BaobabValidationException("The end date must be in the future.");
        if (grant.reason() != null && grant.reason().length() > MAX_REASON)
            throw new BaobabValidationException("Keep the reason under " + MAX_REASON + " characters.");
        String relation = relationOf(type, grant.relation());
        String kind = RecordShare.ROLE.equalsIgnoreCase(grant.recipientType()) ? RecordShare.ROLE : RecordShare.USER;
        BaobabDocument recipient = recipient(kind, grant.recipient());
        String recipientId = recipient.getId().toString();
        String me = TenantContext.requireCurrent().userId();
        String recipientName = nameOf(kind, recipient);
        if (RecordShare.USER.equals(kind) && recipientName.equalsIgnoreCase(me))
            throw new BaobabValidationException("This is your own account. Choose someone else.");

        // One share for each record, recipient and relation: the name makes a second one impossible, also for two people at once.
        String name = UUID.nameUUIDFromBytes((type + ":" + record.getId() + ":" + recipientId + (relation == null ? "" : ":" + relation))
                .getBytes(StandardCharsets.UTF_8)).toString();
        Optional<RecordShare> existing = find(name);
        if (existing.isEmpty() && of(type, record).size() >= MAX_SHARES)
            throw new BaobabValidationException("A record can be shared with at most " + MAX_SHARES + " users and roles. Share with a role instead.");
        boolean renewed = existing.map(RecordShare::expired).orElse(false);
        RecordShare share = existing.orElseGet(RecordShare::new);
        share.setResourceType(SHARES);
        share.setName(name);
        share.setRefType(type);
        share.setRefId(record.getId().toString());
        share.setRefName(record.getName());
        share.setRecipientType(kind);
        share.setRecipientId(recipientId);
        share.setRecipientName(recipientName);
        share.setAccess(level);
        share.setExpiresAt(grant.expiresAt());
        share.setSharedBy(me);
        share.setReason(grant.reason() == null || grant.reason().isBlank() ? null : grant.reason().trim());
        share.setRelation(relation);
        if (existing.isEmpty()) shares.insert(SHARES, share); else shares.save(share);
        record(existing.isEmpty() ? AuditFields.RECORD_SHARED : AuditFields.RECORD_SHARE_CHANGED, share);
        if (existing.isEmpty() || renewed) tell(share);
        return share;
    }

    @Transactional
    public void revoke(String type, String key, String shareId) {
        BaobabDocument record = shareable(type, key);
        RecordShare share = find(shareId)
                .filter(found -> type.equals(found.getRefType()) && record.getId().toString().equals(found.getRefId()))
                .orElseThrow(() -> new BaobabNotFoundException(SHARES, shareId));
        end(share);
    }

    private void end(RecordShare share) {
        shares.delete(share);
        record(AuditFields.RECORD_SHARE_REVOKED, share);
    }

    /** Active users and roles to choose from, for someone who may share this record; they may not read users otherwise. */
    public List<RecipientOption> recipients(String type, String key, String query, int limit) {
        shareable(type, key);
        int size = Math.max(1, Math.min(limit, 50));
        String text = query == null ? "" : query.trim();
        List<RecipientOption> options = new ArrayList<>(people.search(text, size).stream()
                .map(user -> new RecipientOption(RecordShare.USER, user.getId().toString(), People.label(user), People.email(user))).toList());
        for (BaobabDocument role : people.roles(text, size)) {
            options.add(new RecipientOption(RecordShare.ROLE, role.getId().toString(), nameOf(RecordShare.ROLE, role), RecordShare.ROLE));
        }
        return options;
    }

    /** Records shared with the caller or a role they hold, newest first. Ones a record scope still excludes are left out. */
    @Override
    public List<SharedRecord> sharedWithMe(int limit, int offset) {
        Map<String, SharedRecord> records = new LinkedHashMap<>();
        for (RecordShare share : shares.getList(SHARES, access.activeShares(), ListOrder.descending("created_at"),
                Math.max(1, Math.min(limit, 100)), Math.max(0, offset))) {
            BResourceDefinition definition = registry.find(share.getRefType()).orElse(null);
            if (definition == null) continue;
            documents.getDocument(share.getRefType(), share.getRefId())
                    .filter(record -> isFile(share.getRefType()) ? files.readable(record.getId())
                            : access.allows(share.getRefType(), BaobabRecordAccess.READ, record))
                    .ifPresent(record -> records.merge(share.getRefType() + ":" + share.getRefId(),
                            new SharedRecord(share.getRefType(), definition.resourceLabel(), record.getName(),
                                    titleOf(definition, record), share.getAccess(),
                                    share.getExpiresAt(), share.getSharedBy(), share.getCreatedAt()),
                            (first, second) -> RecordShare.EDIT.equals(second.access()) ? second : first));
        }
        return List.copyOf(records.values());
    }

    /** Nothing stays shared with a deleted user or role, and a deleted record leaves no shares behind. */
    private void forget(Document deleted, HookContext context) {
        String type = context.documentType();
        if (type == null || deleted == null || deleted.getId() == null || SHARES.equals(type)) return;
        boolean recipient = BaobabConstants.Resources.USER.equals(type) || BaobabConstants.Resources.ROLE.equals(type);
        if (!recipient && !isFile(type) && registry.find(type).filter(BResourceDefinition::shareable).isEmpty()) return;
        String id = deleted.getId().toString();
        List<FilterCriterion> filters = recipient ? List.of(equal(RecordShare.RECIPIENT_ID, id))
                : List.of(equal(RecordShare.REF_TYPE, type), equal(RecordShare.REF_ID, id));
        List<RecordShare> batch;
        do {
            batch = shares.getList(SHARES, filters, MAX_SHARES, 0);
            batch.forEach(shares::delete);
        } while (batch.size() == MAX_SHARES);
    }

    private boolean mayShare(String type) {
        return registry.find(type).filter(BResourceDefinition::shareable).isPresent() && !isChild(type)
                && security.hasDocumentPermission(type, BaobabRecordAccess.SHARE);
    }

    private BaobabDocument readable(String type, String key) {
        if (isFile(type)) {
            BaobabDocument file = Baobab.asSystem(() -> documents.getDocument(type, key)).filter(found -> files.readable(found.getId()))
                    .orElseThrow(() -> new BaobabNotFoundException(type, key));
            return file;
        }
        writer.require(type, BaobabRecordAccess.READ);
        return writer.find(type, key).orElseThrow(() -> new BaobabNotFoundException(type, key));
    }

    /**
     * Files are framework documents, which are not shared as records; one file is shared to read by anyone who reaches
     * it themselves: its uploader, or someone who may read the record it is attached to.
     */
    private static boolean isFile(String type) {
        return BaobabConstants.Resources.FILE.equals(type);
    }

    private BaobabDocument shareable(String type, String key) {
        BaobabDocument record = readable(type, key);
        if (isFile(type)) {
            if (!files.directly(record.getId())) throw new BaobabPermissionDeniedException("You cannot share this file.");
            return record;
        }
        if (!mayShare(type) || !security.hasDocumentPermission(type, BaobabRecordAccess.READ)
                || !access.within(type, BaobabRecordAccess.DIRECT, record))
            throw new BaobabPermissionDeniedException("You cannot share this " + type + ".");
        return record;
    }

    private boolean isChild(String type) {
        return registry.listAll().stream().flatMap(definition -> definition.fields().stream())
                .anyMatch(field -> field.fieldtype() == BFieldType.TABLE && type.equals(field.options()));
    }

    private BaobabDocument recipient(String kind, String value) {
        if (value == null || value.isBlank()) throw new BaobabValidationException("Choose who to share with.");
        String key = value.trim();
        Optional<BaobabDocument> found = RecordShare.ROLE.equals(kind)
                ? documents.getDocument(BaobabConstants.Resources.ROLE, key)
                        .or(() -> documents.getList(BaobabConstants.Resources.ROLE, List.of(equal("role_name", key)), 1, 0).stream().findFirst())
                : people.active(key);
        return found.orElseThrow(() -> new BaobabValidationException("No active " + kind.toLowerCase() + " \"" + key + "\"."));
    }

    private Optional<RecordShare> find(String name) {
        return shares.getDocument(SHARES, name);
    }

    private List<RecordShare> of(String type, BaobabDocument record) {
        return shares.getList(SHARES, List.of(equal(RecordShare.REF_TYPE, type), equal(RecordShare.REF_ID, record.getId().toString())),
                ListOrder.ascending("recipient_name"), MAX_SHARES, 0);
    }

    /** The relation a grant names, as the document declares it, or null for a plain share. */
    private String relationOf(String type, String relation) {
        if (relation == null || relation.isBlank()) return null;
        return relations.rule(type, relation).map(com.baobab.core.security.RelationRule::name)
                .orElseThrow(() -> new BaobabValidationException(registry.getRequired(type).resourceLabel() + " has no relation \"" + relation.trim()
                        + "\". Declare it in baobab/relations/" + type + ".relations.json."));
    }

    private void record(String action, RecordShare share) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (share.getRelation() != null) details.put(RecordShare.RELATION, share.getRelation());
        details.put("recipient_type", share.getRecipientType());
        details.put("recipient", share.getRecipientName());
        details.put(RecordShare.ACCESS, share.getAccess());
        if (share.getExpiresAt() != null) details.put(RecordShare.EXPIRES_AT, share.getExpiresAt().toString());
        audit.record(AuditEventRequest.builder().action(action).category(AuditCategory.SECURITY).outcome(AuditOutcome.COMPLETED)
                .referenceType(share.getRefType()).referenceId(share.getRefId()).referenceName(share.getRefName())
                .source("sharing").details(details).build());
    }

    /** Tells the recipients once this commits; the record is shared even if the notification cannot be recorded. */
    private void tell(RecordShare share) {
        // Shares Baobab makes itself, such as for a workflow's approvers, come with their own notice ("waiting for your approval").
        if (com.baobab.core.utils.BaobabConstants.DEFAULT_ACTOR.equals(share.getSharedBy())) return;
        notices.send(Baobab.notify(SystemEvents.RECORD_SHARED).document(share.getRefType(), share.getRefName())
                .to(RecordShare.ROLE.equals(share.getRecipientType()) ? Recipient.role(share.getRecipientName())
                        : Recipient.user(share.getRecipientName()))
                .data("shared_by", share.getSharedBy()).data("record", share.getRefName())
                .data("document_type", registry.getRequired(share.getRefType()).resourceLabel())
                .data("can", RecordShare.EDIT.equals(share.getAccess()) ? "open and change" : "open")
                .data("reason", share.getReason() == null ? "" : share.getReason()));
    }

    private ShareView view(RecordShare share) {
        String relation = share.getRelation();
        String label = relation == null ? null : relations.rule(share.getRefType(), relation).map(com.baobab.core.security.RelationRule::label).orElse(relation);
        return new ShareView(share.getName(), share.getRecipientType(), share.getRecipientName(), share.getAccess(),
                share.getExpiresAt(), share.expired(), share.getSharedBy(), share.getReason(), relation, label);
    }

    private static String nameOf(String kind, BaobabDocument recipient) {
        String name = text(recipient, RecordShare.ROLE.equals(kind) ? "role_name" : "email");
        return name.isEmpty() ? recipient.getName() : name;
    }

    private static String text(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        return value == null ? "" : value.toString().trim();
    }

    private static FilterCriterion equal(String field, String value) {
        return new FilterCriterion(field, SqlFilterOperator.EQ, value);
    }
}
