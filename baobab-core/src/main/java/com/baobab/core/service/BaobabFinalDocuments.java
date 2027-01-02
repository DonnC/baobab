package com.baobab.core.service;

import java.util.UUID;
import java.util.Set;
import java.util.HashSet;
import java.util.LinkedHashSet;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.utils.BaobabConstants;
import java.util.LinkedHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Submit, cancel and amend for final documents: records that must not change once done, such as a timesheet that pay
 * was worked out from or a receipt that was handed over. A document type opts in with {@code "submittable": true}.
 *
 * <pre>{@code
 * Baobab.documents("Timesheet").submit("TS-0042");                       // Draft -> Submitted, ON_SUBMIT hooks run
 * Baobab.documents("Timesheet").cancel("TS-0042", "Hours were wrong");   // Submitted -> Cancelled, ON_CANCEL hooks run
 * BaobabDocument copy = Baobab.documents("Timesheet").amend("TS-0042");  // a new draft TS-0042-1, amended_from set
 * }</pre>
 *
 * <p>Each runs as the signed-in person, who needs the {@code submit}, {@code cancel} or {@code amend} action on the
 * record (a role permission's actions, or a share), and runs in one transaction with the hooks it fires, so a hook
 * that throws undoes the whole step. Submit and cancel save the record, so validation and save hooks run too.</p>
 */
@Service
public class BaobabFinalDocuments {

    public static final String SUBMIT = "submit", CANCEL = "cancel", AMEND = "amend";
    /** Longest cancel reason kept. */
    public static final int MAX_REASON = 1000;
    /** Most records named when a cancel is refused because they still link to it. */
    static final int MAX_LISTED = 10;
    /** Most amended copies of one record. */
    static final int MAX_AMENDMENTS = 999;

    private final BResourceRegistry registry;
    private final DocumentServiceRegistry services;
    private final HookManager hooks;
    private final BaobabRecordAccess access;
    private final BaobabDB db;

    public BaobabFinalDocuments(BResourceRegistry registry, DocumentServiceRegistry services, HookManager hooks,
                                BaobabRecordAccess access, BaobabDB db) {
        this.registry = registry;
        this.services = services;
        this.hooks = hooks;
        this.access = access;
        this.db = db;
    }

    /** Submits a draft: from now on only its fields kept editable after submit can change. */
    @Transactional
    public BaobabDocument submit(String documentType, String name) {
        return submit(documentType, name, true);
    }

    /**
     * Submits a draft for trusted server code that already decided it may, such as a workflow's last approval: the
     * person acting stays the actor, but needs no submit action of their own. Never call it with a name from a request
     * without checking first.
     */
    @Transactional
    public BaobabDocument submitTrusted(String documentType, String name) {
        return submit(documentType, name, false);
    }

    private BaobabDocument submit(String documentType, String name, boolean check) {
        BResourceDefinition definition = finalType(documentType);
        BaobabDocument record = check ? record(definition, name, SUBMIT) : found(definition, name);
        if (!record.isDraft()) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + record.getName() + " is already "
                    + (record.isSubmitted() ? "submitted." : "cancelled."));
        }
        fire(documentType, HookEvent.BEFORE_SUBMIT, record, null);
        BaobabDocument saved = move(documentType, record, BaobabConstants.DOCSTATUS_SUBMITTED);
        fire(documentType, HookEvent.ON_SUBMIT, saved, record);
        audit(AuditFields.DOCUMENT_SUBMITTED, documentType, saved, null);
        return saved;
    }

    /** Cancels a submitted record. Refused while submitted records still link to it; the refusal names them. */
    @Transactional
    public BaobabDocument cancel(String documentType, String name, String reason) {
        BResourceDefinition definition = finalType(documentType);
        BaobabDocument record = record(definition, name, CANCEL);
        if (!record.isSubmitted()) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + record.getName()
                    + (record.isCancelled() ? " is already cancelled." : " is a draft; only a submitted record can be cancelled."));
        }
        String why = reason == null ? null : reason.strip();
        if (why != null && why.length() > MAX_REASON) {
            throw new BaobabValidationException("A cancel reason is at most " + MAX_REASON + " characters.");
        }
        refuseWhileLinked(definition, record);
        fire(documentType, HookEvent.BEFORE_CANCEL, record, null);
        if (why != null && !why.isEmpty()) record.setFieldValue(BResourceDefinition.CANCEL_REASON, why);
        BaobabDocument saved = move(documentType, record, BaobabConstants.DOCSTATUS_CANCELLED);
        fire(documentType, HookEvent.ON_CANCEL, saved, record);
        audit(AuditFields.DOCUMENT_CANCELLED, documentType, saved, why);
        return saved;
    }

    /**
     * Makes a new draft from a cancelled record, with its values and child rows, named after it with a revision
     * suffix ({@code TS-0042-1}, {@code TS-0042-2}) and pointing back at it in {@code amended_from}.
     */
    @Transactional
    public BaobabDocument amend(String documentType, String name) {
        BResourceDefinition definition = finalType(documentType);
        BaobabDocument record = record(definition, name, AMEND);
        if (!record.isCancelled()) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + record.getName()
                    + " is not cancelled; cancel it before amending.");
        }
        Map<String, Object> values = new LinkedHashMap<>(DocumentCopy.values(registry, record));
        values.put(BResourceDefinition.AMENDED_FROM, record.getId());
        DocumentService<BaobabDocument> service = service(documentType);
        BaobabDocument copy = blank(service, documentType);
        copy = service.applyInput(documentType, copy, values);
        copy.setFieldValue(BResourceDefinition.AMENDED_FROM, record.getId());
        copy.setName(nextName(service, documentType, record));
        BaobabDocument draft = move(documentType, copy, BaobabConstants.DOCSTATUS_DRAFT);
        fire(documentType, HookEvent.ON_AMEND, draft, record);
        audit(AuditFields.DOCUMENT_AMENDED, documentType, draft, record.getName());
        return draft;
    }

    private BResourceDefinition finalType(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        if (!definition.submittable()) {
            throw new BaobabValidationException(definition.resourceLabel() + " records are not submitted; they stay editable.");
        }
        return definition;
    }

    private BaobabDocument found(BResourceDefinition definition, String name) {
        if (name == null || name.isBlank()) throw new BaobabValidationException("Name the " + definition.resourceLabel() + ".");
        return service(definition.resourceName()).getDocument(definition.resourceName(), name.trim())
                .orElseThrow(() -> new BaobabNotFoundException(definition.resourceLabel(), name));
    }

    /** The record, when the person may do {@code action} on it; missing and refused look the same. */
    private BaobabDocument record(BResourceDefinition definition, String name, String action) {
        BaobabDocument record = found(definition, name);
        if (!access.allows(definition.resourceName(), action, record)) {
            throw new BaobabPermissionDeniedException("Not permitted to " + action + " " + definition.resourceLabel() + " " + record.getName());
        }
        return record;
    }

    /** Submits every draft the filters match, in the background as the current person; returns the background job. */
    public String submitAll(String documentType, List<FilterCriterion> filters) {
        BResourceDefinition definition = finalType(documentType);
        return batch(definition, filters, BaobabConstants.DOCSTATUS_DRAFT, "submit", "Submit " + definition.resourceLabel(),
                Map.of("document_type", documentType));
    }

    /** Cancels every submitted record the filters match, with one reason, in the background; returns the job. */
    public String cancelAll(String documentType, List<FilterCriterion> filters, String reason) {
        BResourceDefinition definition = finalType(documentType);
        return batch(definition, filters, BaobabConstants.DOCSTATUS_SUBMITTED, "cancel", "Cancel " + definition.resourceLabel(),
                Map.of("document_type", documentType, "reason", reason(reason)));
    }

    private static String reason(String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.length() > MAX_REASON) throw new BaobabValidationException("A cancel reason is at most " + MAX_REASON + " characters.");
        return why;
    }

    private String batch(BResourceDefinition definition, List<FilterCriterion> filters, int status, String step,
            String label, Map<String, Object> arguments) {
        // Checked for the type here so nobody starts a job that can only fail; each record is checked again as it moves.
        if (!Baobab.can(definition.resourceName(), step)) {
            throw new BaobabPermissionDeniedException("You may not " + step + " " + definition.resourceLabel() + " records.");
        }
        List<FilterCriterion> matching = new ArrayList<>(filters == null ? List.of() : filters);
        matching.add(new FilterCriterion("docstatus", SqlFilterOperator.EQ, status));
        return Baobab.batches().over(definition.resourceName(), matching).label(label)
                .run(FinalDocumentBatch.BEAN, step, arguments);
    }

    private BaobabDocument move(String documentType, BaobabDocument record, int status) {
        try {
            return FinalDocumentRules.moving(status, () -> service(documentType).save(documentType, record));
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Refuses a cancel while submitted records of a final document type still link to {@code record}. */
    private void refuseWhileLinked(BResourceDefinition definition, BaobabDocument record) {
        List<String> linked = new ArrayList<>();
        for (BResourceDefinition other : registry.listAll()) {
            if (!other.submittable()) continue;
            for (BFieldDefinition field : other.fields()) {
                if (field.fieldtype() != BFieldType.LINK || BResourceDefinition.AMENDED_FROM.equals(field.fieldname())
                        || !definition.resourceName().equals(field.options())) continue;
                int room = MAX_LISTED - linked.size();
                if (room <= 0) break;
                service(other.resourceName()).getList(other.resourceName(), List.of(
                                new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, record.getId()),
                                new FilterCriterion(BaobabConstants.FIELD_DOCSTATUS, SqlFilterOperator.EQ, BaobabConstants.DOCSTATUS_SUBMITTED)),
                        room, 0).forEach(found -> linked.add(other.resourceLabel() + " " + found.getName()));
            }
        }
        linkedThroughRows(definition, record, linked);
        if (!linked.isEmpty()) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + record.getName()
                    + " cannot be cancelled while these submitted records link to it: " + String.join(", ", linked)
                    + ". Cancel them first.");
        }
    }

    /**
     * Adds submitted records whose child rows link to {@code record}, such as invoices whose lines name this item: one
     * query per child type that links here, then one per parent type for the submitted ones, all bounded by the list.
     */
    private void linkedThroughRows(BResourceDefinition definition, BaobabDocument record, List<String> linked) {
        if (record.getId() == null) return;
        Map<String, Set<UUID>> parents = new LinkedHashMap<>();
        Set<String> rowTypes = new HashSet<>();
        for (BResourceDefinition owner : registry.listAll())
            for (BFieldDefinition field : owner.fields())
                if (field.fieldtype() == BFieldType.TABLE && field.options() != null) rowTypes.add(field.options());
        for (BResourceDefinition child : registry.listAll()) {
            if (!rowTypes.contains(child.resourceName())) continue;
            for (BFieldDefinition field : child.fields()) {
                if (field.fieldtype() != BFieldType.LINK || field.storage() != FieldStorage.PHYSICAL
                        || !definition.resourceName().equals(field.options())) continue;
                db.parentsOfRowsLinking(child, field.fieldname(), record.getId(), MAX_LISTED * 10)
                        .forEach(parent -> parents.computeIfAbsent(parent.getKey(), type -> new LinkedHashSet<>()).add(parent.getValue()));
            }
        }
        for (Map.Entry<String, Set<UUID>> byType : parents.entrySet()) {
            BResourceDefinition parent = registry.find(byType.getKey()).orElse(null);
            int room = MAX_LISTED - linked.size();
            if (parent == null || !parent.submittable() || room <= 0) continue;
            service(parent.resourceName()).getList(parent.resourceName(), List.of(
                            new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN, List.copyOf(byType.getValue())),
                            new FilterCriterion(BaobabConstants.FIELD_DOCSTATUS, SqlFilterOperator.EQ, BaobabConstants.DOCSTATUS_SUBMITTED)),
                    room, 0).forEach(found -> linked.add(parent.resourceLabel() + " " + found.getName()));
        }
    }

    /** The next free revision name: TS-0042-1, then TS-0042-2. Amending an amended copy keeps counting from the first. */
    private String nextName(DocumentService<BaobabDocument> service, String documentType, BaobabDocument record) {
        String base = record.getName();
        if (record.fieldValue(BResourceDefinition.AMENDED_FROM) != null) base = base.replaceFirst("-\\d+$", "");
        for (int revision = 1; revision <= MAX_AMENDMENTS; revision++) {
            String candidate = base + "-" + revision;
            if (service.getDocument(documentType, candidate).isEmpty()) return candidate;
        }
        throw new BaobabValidationException(base + " has been amended " + MAX_AMENDMENTS + " times already.");
    }

    private void fire(String documentType, HookEvent event, BaobabDocument document, BaobabDocument before) {
        hooks.fire(documentType, event, document, HookContext.fromTenantContext(document, before, event,
                Map.of(BaobabConstants.Metadata.DOCUMENT_TYPE, documentType)));
    }

    private static void audit(String action, String documentType, BaobabDocument record, String detail) {
        AuditExecutionContext.action(action, AuditCategory.DOCUMENT);
        AuditExecutionContext.target(documentType, record.getId() == null ? null : record.getId().toString(), record.getName());
        if (detail != null && !detail.isBlank()) AuditExecutionContext.details(Map.of("detail", detail));
    }

    @SuppressWarnings("unchecked")
    private DocumentService<BaobabDocument> service(String documentType) {
        return (DocumentService<BaobabDocument>) services.getServiceByName(documentType)
                .orElseThrow(() -> new BaobabNotFoundException("Resource", documentType));
    }

    private static BaobabDocument blank(DocumentService<BaobabDocument> service, String documentType) {
        BaobabDocument document;
        try {
            document = service.getDocClass() == BaobabDocument.class ? new GenericDocument()
                    : service.getDocClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot create a " + documentType, failure);
        }
        document.setResourceType(documentType);
        return document;
    }
}
