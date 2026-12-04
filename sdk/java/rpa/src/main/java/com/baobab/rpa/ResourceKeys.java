package com.baobab.rpa;

import com.baobab.core.automation.*;
import java.util.Map;

/** Exclusive account identity is separate from a provider's implementation key. Never put credentials in it. */
public final class ResourceKeys {
    private ResourceKeys() {}
    public static String resolve(AutomationDefinition.Node node, Map<String,Object> input) {
        if (node.resource()==null) {
            if (node.options().resourceKeyInput()!=null) throw new AutomationValidationException("INVALID_RESOURCE_BINDING","A binding needs a resource provider");
            return null;
        }
        String field=node.options().resourceKeyInput();
        if (field==null) return node.resource();
        Object value=input.get(field);
        if (!(value instanceof String reference) || !reference.matches("[a-zA-Z0-9_.-]{1,80}"))
            throw new AutomationValidationException("INVALID_CREDENTIAL_REFERENCE","Use a non-secret opaque credential reference");
        String key=node.resource()+":"+reference;
        if (key.length()>200) throw new AutomationValidationException("RESOURCE_KEY_TOO_LONG","Account resource key exceeds 200 characters");
        return key;
    }
}
