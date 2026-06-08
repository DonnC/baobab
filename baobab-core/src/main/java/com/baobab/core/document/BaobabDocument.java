package com.baobab.core.document;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Base document for all Baobab resources.
 * Provides ergonomic instance helpers like save() and insert().
 */
@Getter
@Setter
@ToString
@NoArgsConstructor
public abstract class BaobabDocument implements Document {

    private UUID id;
    private String name;
    private String tenantId;
    private String owner;
    private String createdBy;
    private Instant createdAt;
    private String modifiedBy;
    private Instant modifiedAt;
    private Long version = 0L;
    private Integer docstatus = 0;

    private final Map<String, Object> additionalData = new LinkedHashMap<>();
    private final List<PendingRelatedDocument> pendingRelatedDocuments = new ArrayList<>();

    @JsonIgnore
    protected transient DocumentService<? extends BaobabDocument> service;

    @JsonIgnore
    private transient String resourceType;

    @Override
    public Map<String, Object> getData() {
        return additionalData;
    }

    @Override
    public void setData(Map<String, Object> values) {
        additionalData.clear();
        if (values != null) {
            additionalData.putAll(values);
        }
    }

    public List<PendingRelatedDocument> getPendingRelatedDocuments() {
        return List.copyOf(pendingRelatedDocuments);
    }

    public void clearPendingRelatedDocuments() {
        pendingRelatedDocuments.clear();
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D addComment(String commentType, String content, String author) {
        GenericDocument comment = new GenericDocument();
        comment.setId(UUID.randomUUID());
        comment.setName(UUID.randomUUID().toString());
        comment.getData().put(BaobabConstants.CommentFields.TYPE, commentType);
        comment.getData().put(BaobabConstants.CommentFields.AUTHOR, author);
        comment.getData().put(BaobabConstants.CommentFields.CONTENT, content);
        queueRelatedDocument(
                BaobabConstants.Resources.COMMENT,
                comment,
                BaobabConstants.CommentFields.REFERENCE_DOCTYPE,
                BaobabConstants.CommentFields.REFERENCE_NAME);
        return (D) this;
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D attachFile(String fileName, String fileUrl, boolean isPrivate) {
        GenericDocument file = new GenericDocument();
        file.setId(UUID.randomUUID());
        file.setName(UUID.randomUUID().toString());
        file.getData().put(BaobabConstants.FileFields.FILE_NAME, fileName);
        file.getData().put(BaobabConstants.FileFields.FILE_URL, fileUrl);
        file.getData().put(BaobabConstants.FileFields.IS_PRIVATE, isPrivate);
        queueRelatedDocument(
                BaobabConstants.Resources.FILE,
                file,
                BaobabConstants.FileFields.ATTACHED_TO_DOCTYPE,
                BaobabConstants.FileFields.ATTACHED_TO_NAME);
        return (D) this;
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D recordWorkflowAction(
            String action,
            String currentState,
            String nextState,
            String completedBy) {
        GenericDocument workflowAction = new GenericDocument();
        workflowAction.setId(UUID.randomUUID());
        workflowAction.setName(UUID.randomUUID().toString());
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.ACTION, action);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.CURRENT_STATE, currentState);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.NEXT_STATE, nextState);
        workflowAction.getData().put(BaobabConstants.WorkflowActionFields.COMPLETED_BY, completedBy);
        queueRelatedDocument(
                BaobabConstants.Resources.WORKFLOW_ACTION,
                workflowAction,
                BaobabConstants.WorkflowActionFields.REFERENCE_DOCTYPE,
                BaobabConstants.WorkflowActionFields.REFERENCE_NAME);
        return (D) this;
    }

    public void queueRelatedDocument(
            String resourceName,
            BaobabDocument relatedDocument,
            String parentDoctypeField,
            String parentNameField) {
        pendingRelatedDocuments.add(new PendingRelatedDocument(
                resourceName,
                relatedDocument,
                parentDoctypeField,
                parentNameField));
    }

    @JsonIgnore
    public String persistenceAdapterKey() {
        return null;
    }

    // Ergonomic Instance Helpers

    @SuppressWarnings("unchecked")
    protected <D extends BaobabDocument> DocumentService<D> ensureServiceAttached() {
        if (this.service != null) {
            return (DocumentService<D>) this.service;
        }
        var registry = DocumentServiceProvider.registry();
        var svcOpt = registry.getService((Class<D>) this.getClass());
        if (svcOpt.isPresent()) {
            this.service = svcOpt.get();
            return (DocumentService<D>) this.service;
        }

        // Try fallback by name
        var svcByName = registry.getServiceByName(this.getClass().getSimpleName());
        if (svcByName.isPresent()) {
            this.service = svcByName.get();
            return (DocumentService<D>) this.service;
        }

        throw new BaobabConfigurationException("No DocumentService registered for " + this.getClass().getSimpleName());
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D save() {
        DocumentService<D> svc = ensureServiceAttached();
        return svc.save((D) this);
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D insert() {
        // For insert, we expect ID to be null or handled by service
        DocumentService<D> svc = ensureServiceAttached();
        return svc.save((D) this);
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> void deleteDoc() {
        DocumentService<D> svc = ensureServiceAttached();
        svc.delete((D) this);
    }
}
