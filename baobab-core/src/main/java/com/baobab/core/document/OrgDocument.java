package com.baobab.core.document;

/**
 * Base class for organization-scoped Baobab documents.
 *
 * <p>
 * Baobab's primary multi-tenant execution model maps one active
 * organization to one tenant context. This type keeps that meaning explicit for
 * generated and handwritten business documents without duplicating storage
 * fields. The persisted column remains {@code tenant_id}; this class simply
 * exposes organization-centric accessors that read and write the same value.
 * </p>
 */
public abstract class OrgDocument extends BaobabDocument {

    /**
     * Returns the active organization identifier for this document.
     *
     * @return organization identifier, backed by {@code tenantId}
     */
    public String getOrgId() {
        return getTenantId();
    }

    /**
     * Assigns the active organization identifier for this document.
     *
     * @param orgId organization identifier, persisted via {@code tenantId}
     */
    public void setOrgId(String orgId) {
        setTenantId(orgId);
    }
}
