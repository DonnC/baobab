package com.baobab.core.persistence;

/**
 * Explicit access modes for BaobabDB raw SQL execution.
 *
 * <p>The framework distinguishes ordinary tenant-scoped reads from privileged
 * framework-internal reads so advanced SQL remains powerful without hiding the
 * security trade-offs behind a single ambiguous method.</p>
 */
public enum RawSqlMode {
    TENANT_SCOPED,
    PRIVILEGED
}
