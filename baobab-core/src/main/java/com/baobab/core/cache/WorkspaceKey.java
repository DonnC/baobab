package com.baobab.core.cache;

/** A cache key within one workspace. A record, so other servers can rebuild it to drop the same entry. */
public record WorkspaceKey(String workspace, Object key) {
}
