package com.baobab.core.hooks;

import com.baobab.core.document.Document;

/**
 * Functional contract for lifecycle hooks that operate on Baobab documents.
 */
@FunctionalInterface
public interface DocumentHook {

    void run(Document document, HookContext context);
}
