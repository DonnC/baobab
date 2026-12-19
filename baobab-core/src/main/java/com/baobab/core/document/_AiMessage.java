package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link AiMessage}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _AiMessage extends BaobabDocument {

    private String conversation;
    private String role;
    private String status;
    private Integer inputTokens;
    private Integer outputTokens;

    /** Provider-neutral message parts as JSON (text, tool calls, tool results). */
    public String getContent() { Object value = getData().get("content"); return value == null ? null : value.toString(); }
    public void setContent(String value) { putDataValue("content", value); }
}
