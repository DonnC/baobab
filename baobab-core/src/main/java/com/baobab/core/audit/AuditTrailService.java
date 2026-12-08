package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SaveOptions;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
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
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;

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
                        java.time.Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                        Map.of("documentType", documentType));
            }
        } catch (Exception exception) {
            throw new com.baobab.core.exception.BaobabPersistenceException(
                    "Failed to audit document " + doc.getName(), exception);
        }
    }

    private Map<String, Object> calculateDiff(
            BResourceDefinition definition,
            BaobabDocument oldDocument,
            BaobabDocument newDocument) {
        Map<String, Object> changes = new LinkedHashMap<>();

        for (BFieldDefinition field : definition.fields()) {
            Object oldValue = readFieldValue(oldDocument, field);
            Object newValue = readFieldValue(newDocument, field);
            if (!Objects.equals(oldValue, newValue)) {
                boolean secret = field.fieldtype() == com.baobab.core.metadata.BFieldType.SECRET
                        || BaobabConstants.SECRET_FIELDS.contains(field.fieldname());
                Map<String, Object> values = new LinkedHashMap<>();
                values.put(BaobabConstants.VersionFields.DIFF_OLD, secret && oldValue != null ? BaobabConstants.MASKED_VALUE : oldValue);
                values.put(BaobabConstants.VersionFields.DIFF_NEW, secret && newValue != null ? BaobabConstants.MASKED_VALUE : newValue);
                changes.put(field.fieldname(), values);
            }
        }

        return changes;
    }

    private Object readFieldValue(BaobabDocument document, BFieldDefinition field) {
        if (field.storage() == FieldStorage.JSONB) {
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
