package com.baobab.core.security;

import com.baobab.core.exception.BaobabValidationException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Provider-owned profile. externalId is stable within its provider; email is mutable. */
public record BaobabUserProfile(String externalId, String email, String firstName, String lastName,
                               String phone, boolean enabled, Map<String, Object> additionalData) {
    public BaobabUserProfile {
        if (externalId == null || externalId.isBlank() || externalId.length() > 255)
            throw new BaobabValidationException("A provider profile needs a stable external ID");
        if (email == null || email.isBlank() || email.length() > 254)
            throw new BaobabValidationException("A provider profile needs an email");
        additionalData = additionalData == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(additionalData));
    }
    public BaobabUserProfile(String externalId, String email, String firstName) {
        this(externalId, email, firstName, null, null, true, Map.of());
    }
}
