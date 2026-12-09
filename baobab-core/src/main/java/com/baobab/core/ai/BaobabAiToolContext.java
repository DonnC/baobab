package com.baobab.core.ai;

/**
 * Where a tool call happens.
 *
 * @param conversation  the conversation id
 * @param documentType  for a chat beside a form, the form's document type; otherwise null
 * @param recordName    for a record chat, the record's name; null for a global chat or a new, unsaved record
 * @param developerMode whether the site runs in developer (builder) mode, where source tools are offered
 */
public record BaobabAiToolContext(String conversation, String documentType, String recordName, boolean developerMode) {
    /** A chat about a saved record. */
    public boolean recordChat() { return documentType != null && recordName != null; }

    /** A chat about a new record the user is filling in and has not saved yet. */
    public boolean draftChat() { return documentType != null && recordName == null; }

    /** A chat beside a form, saved or new, whose fields the assistant may suggest values for. */
    public boolean formChat() { return documentType != null; }
}
