package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link AiConversation}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _AiConversation extends BaobabDocument {

    private String title;
    private String mode;
    /** The agent this conversation is with; {@code assistant} when blank. */
    private String agent;
    private String documentType;
    private String recordName;
    private String provider;
    private String model;
    private Integer inputTokens;
    private Integer outputTokens;
    /** Removed from the owner's chat list; the conversation and its messages are kept. */
    private Boolean archived;

    /** Document types the user allowed the assistant to read for this conversation, one per line. */
    public String getAllowedReads() { Object value = getData().get("allowed_reads"); return value == null ? null : value.toString(); }
    public void setAllowedReads(String value) { putDataValue("allowed_reads", value); }

}
