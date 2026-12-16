package com.baobab.core.exception;

import java.util.List;

/** An app's own error codes. Publish it as a bean; Desk then explains the codes to people who search for them. */
public interface ErrorCodeCatalog {
    /** All with the same prefix, which no other app uses. */
    List<ErrorCode> codes();
}
