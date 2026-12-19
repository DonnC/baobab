package com.baobab.core.audit;

/** Commit notification only: historical values remain behind the authorized Version reader. */
public record VersionRecordedEvent(String tenant, String documentType, String documentId, String versionName) {}
