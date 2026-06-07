package com.baobab.core.domain;

import com.baobab.core.document.BaobabDocument;

/**
 * Legacy compatibility class — previously used as a base for resource-centric
 * documents.
 * Retained here to avoid breaking downstream callers. New code should extend
 * BaobabDocument directly.
 */
public class BaseBResource extends BaobabDocument {

    public Object getDynamicValue(String key) {
        return getData().get(key);
    }

    public void setDynamicValue(String key, Object value) {
        getData().put(key, value);
    }
}
