package com.baobab.core.document;

/**
 * Deferred related document to be persisted after the parent document has been
 * saved and assigned its final identity.
 */
public record PendingRelatedDocument(
        String resourceName,
        BaobabDocument document,
        String parentDocumentTypeField,
        String parentIdField
) {
}
