package com.baobab.core.document;

import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;

public class Version extends _Version {
    /** The stored diff is structured JSON; the text field must never expose Java Map.toString(). */
    @Override public String getChanges() {
        Object value = getData().get(BaobabConstants.VersionFields.CHANGES);
        return value == null ? null : value instanceof String text ? text : BaobabJsonUtils.toJson(value);
    }
}
