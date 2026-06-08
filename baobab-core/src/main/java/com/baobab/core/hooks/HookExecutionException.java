package com.baobab.core.hooks;

import com.baobab.core.exception.BaobabHookInvocationException;

public class HookExecutionException extends BaobabHookInvocationException {

    public HookExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
