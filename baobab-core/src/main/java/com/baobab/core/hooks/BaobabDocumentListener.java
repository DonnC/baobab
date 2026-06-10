package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;

/**
 * Structured lifecycle contract for heavyweight Baobab documents.
 */
public interface BaobabDocumentListener<T extends BaobabDocument> {

    default int order() {
        return 50;
    }

    default void onBeforeValidate(HookContext context) {
    }

    default void onBeforeSave(HookContext context) {
    }

    default void onAfterSave(HookContext context) {
    }

    default void onBeforeDelete(HookContext context) {
    }

    default void onAfterDelete(HookContext context) {
    }
}
