package com.baobab.core.exception;

/** A failure with a declared {@link ErrorCode}. Throw it with {@link ErrorCode#failure(String)}. */
public class BaobabCodedException extends BaobabException {
    private final ErrorCode code;

    BaobabCodedException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    @Override
    public int getStatusCode() {
        return code.status();
    }

    @Override
    public String getStatusReason() {
        return code.reason();
    }

    @Override
    public ErrorCode code() {
        return code;
    }
}
