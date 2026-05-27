package com.baobab.server.api.dto;

import lombok.Builder;

/**
 * API-facing summary of an installed Baobab app.
 *
 * <p>The server keeps this DTO separate from the internal manifest model so the
 * public payload can evolve without leaking implementation details from module
 * bootstrapping or future registry storage concerns.</p>
 *
 * @param appId stable app identifier
 * @param appName technical module name
 * @param appLabel human-friendly label
 * @param version installed module version
 * @param enabled whether the app is currently enabled
 * @param installed whether the app is installed
 */
@Builder
public record BaobabAppSummaryResponse(
        String appId,
        String appName,
        String appLabel,
        String version,
        boolean enabled,
        boolean installed
) {
}

