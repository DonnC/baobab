package com.baobab.core.document;

import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.service.DocumentService;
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
        comment.getData().put("comment_type", commentType);
        comment.getData().put("comment_by", author);
        comment.getData().put("content", content);
        queueRelatedDocument("Comment", comment, "reference_doctype", "reference_name");
        return (D) this;
    }

    @SuppressWarnings("unchecked")
    public <D extends BaobabDocument> D attachFile(String fileName, String fileUrl, boolean isPrivate) {
        GenericDocument file = new GenericDocument();
        file.setId(UUID.randomUUID());
        file.setName(UUID.randomUUID().toString());
        file.getData().put("file_name", fileName);
        file.getData().put("file_url", fileUrl);
        file.getData().put("is_private", isPrivate);
        queueRelatedDocument("File", file, "attached_to_doctype", "attached_to_name");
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
        workflowAction.getData().put("action", action);
        workflowAction.getData().put("current_state", currentState);
        workflowAction.getData().put("next_state", nextState);
        workflowAction.getData().put("completed_by", completedBy);
        queueRelatedDocument("WorkflowAction", workflowAction, "reference_doctype", "reference_name");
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

        throw new IllegalStateException("No DocumentService registered for " + this.getClass().getSimpleName());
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
