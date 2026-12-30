package com.baobab.core.exception;

/**
 * A sensitive change asked the signed-in person to confirm who they are, and they have not done so in the last few
 * minutes. Desk and the portal client send them to the confirmation page; after it, they do the change again.
 */
public class BaobabConfirmationRequiredException extends BaobabPermissionDeniedException {

    public BaobabConfirmationRequiredException(String message) {
        super(message);
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.CONFIRM_FIRST;
    }
}
