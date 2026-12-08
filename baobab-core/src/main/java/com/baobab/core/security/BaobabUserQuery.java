package com.baobab.core.security;

import com.baobab.core.exception.BaobabValidationException;

/** A bounded directory query. Cursors are opaque and provider-owned. */
public record BaobabUserQuery(String tenantId, String search, int limit, String cursor) {
    public BaobabUserQuery {
        if (tenantId == null || tenantId.isBlank() || limit < 1 || limit > 500)
            throw new BaobabValidationException("A user query needs a tenant and limit between 1 and 500");
        if (search != null && search.length() > 254) throw new BaobabValidationException("User search is too long");
    }
    public BaobabUserQuery(String tenantId, String search) { this(tenantId, search, 100, null); }
}
