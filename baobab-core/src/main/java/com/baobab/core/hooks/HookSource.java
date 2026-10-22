package com.baobab.core.hooks;

enum HookSource {
    SYSTEM(0),
    DOCUMENT_LISTENER(1),
    ANNOTATED(2);

    private final int precedence;

    HookSource(int precedence) {
        this.precedence = precedence;
    }

    int precedence() {
        return precedence;
    }
}
