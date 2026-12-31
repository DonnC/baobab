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

    /** Before a final document is submitted; throw to refuse. */
    default void onBeforeSubmit(HookContext context) {
    }

    /** After a record was submitted, in the same transaction. */
    default void onSubmit(HookContext context) {
    }

    /** Before a submitted record is cancelled; throw to refuse. */
    default void onBeforeCancel(HookContext context) {
    }

    /** After a record was cancelled, in the same transaction: undo what {@link #onSubmit} did. */
    default void onCancel(HookContext context) {
    }

    /** After a cancelled record was amended; the context's document is the new draft, its old document the cancelled one. */
    default void onAmend(HookContext context) {
    }
}
