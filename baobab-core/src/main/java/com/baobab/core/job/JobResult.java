package com.baobab.core.job;

/** Small JSON values or references; large results belong in normal private Files/app records. */
public record JobResult(Kind kind, Object value, String documentType, String name) {
    public enum Kind { JSON, DOCUMENT, FILE }
    public JobResult {
        if (kind == null) throw new com.baobab.core.exception.BaobabValidationException("Unknown job result kind");
        if (kind != Kind.JSON && (name == null || name.isBlank() || name.length() > 255)) throw new com.baobab.core.exception.BaobabValidationException("A result reference needs a name");
        if (kind == Kind.DOCUMENT && (documentType == null || documentType.isBlank() || documentType.length() > 140)) throw new com.baobab.core.exception.BaobabValidationException("A document result needs a document type");
        if (kind == Kind.FILE) { try { java.util.UUID.fromString(name); } catch (IllegalArgumentException error) { throw new com.baobab.core.exception.BaobabValidationException("A File result needs a UUID", error); } }
    }
    public static JobResult json(Object value) { return new JobResult(Kind.JSON, value, null, null); }
    public static JobResult document(String type, String name) { return new JobResult(Kind.DOCUMENT, null, type, name); }
    public static JobResult file(java.util.UUID id) { return new JobResult(Kind.FILE, null, "File", id.toString()); }
}
