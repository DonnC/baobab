package com.baobab.core.realtime;

/** Records of one type were added, changed or deleted in a workspace. It names no record. */
public record DocumentsChangedEvent(String tenant, String documentType) {
}
