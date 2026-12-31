package com.baobab.core.exception;

/** Printing failures share one exception with a stable reason. */
public class BaobabPrintException extends BaobabException {
    public enum Reason {
        /** PDF output needs the baobab-pdf module (or another {@code BaobabPdfRenderer}), which this server lacks. */
        NOT_INSTALLED(501),
        /** The record, a table in it or the produced page is over a printing limit. */
        TOO_LARGE(413),
        /** Too many documents are being printed at once; a moment later works. */
        BUSY(429),
        /** The print layout has an error: its template, paper or target. */
        INVALID_LAYOUT(400),
        /** The renderer failed. */
        FAILED(500);

        private final int status;
        Reason(int status) { this.status = status; }
    }

    private final Reason reason;

    public BaobabPrintException(Reason reason, String message) { this(reason, message, null); }
    public BaobabPrintException(Reason reason, String message, Throwable cause) { super(message, cause); this.reason = reason; }

    public Reason getReason() { return reason; }
    @Override public int getStatusCode() { return reason.status; }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public String getErrorReason() { return reason.name(); }
    @Override public ErrorCode code() {
        return switch (reason) {
            case NOT_INSTALLED -> BaobabErrors.NOT_OFFERED;
            case TOO_LARGE -> BaobabErrors.FILE_TOO_LARGE;
            case BUSY -> BaobabErrors.TOO_MANY;
            case INVALID_LAYOUT -> BaobabErrors.INVALID;
            case FAILED -> BaobabErrors.PRINT_FAILED;
        };
    }
}
