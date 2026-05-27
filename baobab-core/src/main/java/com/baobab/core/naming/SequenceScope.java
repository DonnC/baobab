package com.baobab.core.naming;

import lombok.Builder;

/**
 * Identifies a naming sequence bucket.
 *
 * <p>The bucket is intentionally resolved down to the tenant, resource, and
 * concrete prefix so that period-sensitive naming series such as yearly or
 * monthly identifiers reset by changing scope instead of mutating stateful
 * counters in place.</p>
 *
 * @param tenantId active tenant identity
 * @param resourceName logical resource name
 * @param resolvedPrefix literal prefix produced from the naming expression
 * @param digits width of the numeric sequence segment
 */
@Builder
public record SequenceScope(
        String tenantId,
        String resourceName,
        String resolvedPrefix,
        int digits
) {
}

