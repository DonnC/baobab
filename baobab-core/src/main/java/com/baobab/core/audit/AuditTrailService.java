package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SaveOptions;
import com.baobab.core.utils.BaobabConstants;
import java.math.BigDecimal;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

@Component
@Slf4j
public class AuditTrailService {

    private final BResourceRegistry resourceRegistry;
    private final BaobabDB baobabDB;
    private final BaobabMetrics metrics;
    @Autowired
    private ApplicationEventPublisher events;

    public AuditTrailService(
            HookManager hookManager,
            BResourceRegistry resourceRegistry,
            BaobabDB baobabDB,
            BaobabMetrics metrics) {
        this.resourceRegistry = resourceRegistry;
        this.baobabDB = baobabDB;
        this.metrics = metrics;
        hookManager.registerSystemHook(HookEvent.BEFORE_SAVE, this::injectSystemMetadata);
        hookManager.registerSystemHook(HookEvent.AFTER_SAVE, this::captureVersionIfEnabled);
    }

    private void injectSystemMetadata(Document doc, HookContext ctx) {
        Instant now = Instant.now();
        String actor = ctx.userId();

        if (doc.getCreatedAt() == null) {
            doc.setCreatedAt(now);
            doc.setCreatedBy(actor);
            doc.setOwner(actor);
            doc.setVersion(0L);
        }

        doc.setModifiedAt(now);
        doc.setModifiedBy(actor);
    }

    private void captureVersionIfEnabled(Document doc, HookContext ctx) {
        long startedAt = System.nanoTime();
        String documentType = (String) ctx.metadata().get(BaobabConstants.Metadata.DOCUMENT_TYPE);
        if (documentType == null || BaobabConstants.Resources.VERSION.equals(documentType) || ctx.oldDocument() == null) {
            return;
        }

        try {
            BResourceDefinition definition = resourceRegistry.getRequired(documentType);
            if (!definition.trackChanges()) {
                return;
            }

            Map<String, Object> changes = calculateDiff(definition, ctx.oldDocument(), (BaobabDocument) doc);
            if (changes.isEmpty()) {
                return;
            }

            BResourceDefinition versionDefinition = resourceRegistry.getRequired(BaobabConstants.Resources.VERSION);
            GenericDocument versionDocument = new GenericDocument();
            versionDocument.setId(UUID.randomUUID());
            versionDocument.setName(UUID.randomUUID().toString());
            versionDocument.setTenantId(doc.getTenantId());
            versionDocument.setOwner(ctx.userId());
            versionDocument.setCreatedBy(ctx.userId());
            versionDocument.setModifiedBy(ctx.userId());
            versionDocument.setCreatedAt(doc.getModifiedAt() != null ? doc.getModifiedAt() : Instant.now());
            versionDocument.setModifiedAt(doc.getModifiedAt() != null ? doc.getModifiedAt() : Instant.now());
            versionDocument.setDocstatus(0);
            versionDocument.getData().put(BaobabConstants.VersionFields.REFERENCE_TYPE, documentType);
            versionDocument.getData().put(BaobabConstants.VersionFields.REFERENCE_ID, doc.getId());
            versionDocument.getData().put(BaobabConstants.VersionFields.CHANGED_BY, ctx.userId());
            versionDocument.getData().put(BaobabConstants.VersionFields.CHANGES, changes);

            baobabDB.save(versionDefinition, versionDocument, SaveOptions.appendOnlyInsert());
            ctx.sharedState().put(AuditFields.VERSION_ID, versionDocument.getName());
            if (events != null) events.publishEvent(new VersionRecordedEvent(doc.getTenantId(),documentType,doc.getId().toString(),versionDocument.getName()));
            if (metrics != null) {
                metrics.recordTimer(
                        BaobabConstants.Metrics.AUDIT_SAVE,
                        Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                        Map.of("documentType", documentType));
            }
        } catch (Exception exception) {
            throw new BaobabPersistenceException(
                    "Failed to audit document " + doc.getName(), exception);
        }
    }

    /** 2 and 2.0 are the same value; a record read back from the database may carry either. */
    static boolean sameNumber(Object oldValue, Object newValue) {
        if (!(oldValue instanceof Number a) || !(newValue instanceof Number b)) return false;
        try {
            return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0;
        } catch (NumberFormatException notFinite) {
            return false;
        }
    }

    /** A final document's status as people read it: Draft, Submitted or Cancelled. */
    public static String status(BaobabDocument document) {
        if (document == null) return null;
        return document.isSubmitted() ? "Submitted" : document.isCancelled() ? "Cancelled" : "Draft";
    }

    private Map<String, Object> calculateDiff(
            BResourceDefinition definition,
            BaobabDocument oldDocument,
            BaobabDocument newDocument) {
        Map<String, Object> changes = new LinkedHashMap<>();

        for (BFieldDefinition field : definition.fields()) {
            Object oldValue = readFieldValue(oldDocument, field);
            Object newValue = readFieldValue(newDocument, field);
            if (!Objects.equals(oldValue, newValue) && !sameNumber(oldValue, newValue) && !sameRows(definition, field, oldValue, newValue)) {
                boolean secret = isSecret(field);
                if (field.fieldtype() == BFieldType.TABLE) {
                    oldValue = rows(field, oldValue);
                    newValue = rows(field, newValue);
                }
                Map<String, Object> values = new LinkedHashMap<>();
                values.put(BaobabConstants.VersionFields.DIFF_OLD, secret && oldValue != null ? BaobabConstants.MASKED_VALUE : oldValue);
                values.put(BaobabConstants.VersionFields.DIFF_NEW, secret && newValue != null ? BaobabConstants.MASKED_VALUE : newValue);
                changes.put(field.fieldname(), values);
            }
        }
        if (definition.submittable() && oldDocument != null && !Objects.equals(status(oldDocument), status(newDocument))) {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put(BaobabConstants.VersionFields.DIFF_OLD, status(oldDocument));
            values.put(BaobabConstants.VersionFields.DIFF_NEW, status(newDocument));
            changes.put(BaobabConstants.FIELD_DOCSTATUS, values);
        }

        return changes;
    }

    private static boolean isSecret(BFieldDefinition field) {
        return field.fieldtype() == BFieldType.SECRET || BaobabConstants.SECRET_FIELDS.contains(field.fieldname());
    }

    /** A table's rows by field name, with their secrets masked. */
    private Object rows(BFieldDefinition table, Object value) {
        BResourceDefinition child = table.options() == null ? null : resourceRegistry.find(table.options()).orElse(null);
        if (child == null || !(value instanceof List<?> documents)) {
            return value;
        }
        return documents.stream().map(entry -> {
            if (!(entry instanceof BaobabDocument document)) {
                return entry;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put(BaobabConstants.FIELD_ID, document.getId());
            for (BFieldDefinition field : child.fields()) {
                Object cell = readFieldValue(document, field);
                row.put(field.fieldname(), cell != null && isSecret(field) ? BaobabConstants.MASKED_VALUE : cell);
            }
            return row;
        }).toList();
    }

    /** A save moves a row's version on only when it writes the row, so rows at the same version have not changed. */
    private static boolean sameRows(BResourceDefinition definition, BFieldDefinition field, Object before, Object after) {
        if (field.fieldtype() != BFieldType.TABLE || definition.persistenceAdapter() != null
                || !(before instanceof List<?> old) || !(after instanceof List<?> saved) || old.size() != saved.size()) {
            return false;
        }
        for (int index = 0; index < old.size(); index++) {
            if (!(old.get(index) instanceof BaobabDocument was) || !(saved.get(index) instanceof BaobabDocument is)
                    || was.getId() == null || !was.getId().equals(is.getId()) || was.getModifiedAt() == null
                    || !was.getModifiedAt().equals(is.getModifiedAt()) || !Objects.equals(was.getVersion(), is.getVersion())) {
                return false;
            }
        }
        return true;
    }

    private Object readFieldValue(BaobabDocument document, BFieldDefinition field) {
        // A typed document keeps its rows in a property, which is also what a save reads.
        if (field.storage() == FieldStorage.JSONB && field.fieldtype() != BFieldType.TABLE) {
            return document.getData().get(field.fieldname());
        }

        BeanWrapper wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String propertyName = toCamelCase(field.fieldname());
        if (wrapper.isReadableProperty(propertyName)) {
            return wrapper.getPropertyValue(propertyName);
        }
        return document.getData().get(field.fieldname());
    }
}
