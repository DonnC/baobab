package com.baobab.core.controller;

import com.baobab.core.document.Document;

/**
 * Abstract base class for document-specific lifecycle logic.
 *
 * @param <T> The document type this controller handles
 */
public abstract class BaobabDocumentController<T extends Document> {

    public void validate(T doc) {
    }

    public void beforeSave(T doc) {
    }

    public void afterSave(T doc) {
    }

    public void onSubmit(T doc) {
    }

    public void onCancel(T doc) {
    }
}
