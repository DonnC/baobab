package com.baobab.core.exception;

/**
 * Framework-native validation failure used when document rules reject input.
 */
public class BaobabValidationException extends BaobabException {

    public BaobabValidationException(String message) {
        super(message);
    }
}
