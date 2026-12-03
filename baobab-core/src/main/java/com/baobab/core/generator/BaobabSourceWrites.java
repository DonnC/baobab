package com.baobab.core.generator;

import java.nio.file.Path;

/**
 * Told about every source file the running server writes or deletes itself, such as a document's layout
 * after a Desk design save. The development loop uses it to tell these apart from a developer's own edits:
 * the running server already has its own changes, so they need no rebuild or restart.
 */
public interface BaobabSourceWrites {

    BaobabSourceWrites NONE = path -> {
    };

    /** Call after the file at {@code path} was written or deleted. */
    void record(Path path);
}
