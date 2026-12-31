package com.baobab.core.persistence;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Applies {@code baobab.pages.size}, the page size framework reads use when none is given. */
@Component
class BaobabPagesSettings {
    private static final int STANDARD = 200;

    BaobabPagesSettings(@Value("${baobab.pages.size:200}") int size) {
        BaobabPages.useDefaultSize(size);
    }

    @PreDestroy
    void reset() {
        BaobabPages.useDefaultSize(STANDARD);
    }
}
