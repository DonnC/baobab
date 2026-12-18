package com.baobab.server.auth;

import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.http.HttpServletRequest;

/** The workspace a request names, in its header or, for links to files, in the address. */
public final class BaobabRequestTenant {

    private BaobabRequestTenant() {
    }

    /** The named workspace, or null. */
    public static String named(HttpServletRequest request) {
        String tenant = request.getHeader(BaobabConstants.HEADER_TENANT);
        if (tenant == null || tenant.isBlank()) {
            tenant = request.getParameter(BaobabConstants.FileStorage.QUERY_PARAM_TENANT);
        }
        return tenant == null || tenant.isBlank() ? null : tenant;
    }

    public static String of(HttpServletRequest request) {
        String named = named(request);
        return named == null ? BaobabConstants.DEFAULT_TENANT : named;
    }
}
