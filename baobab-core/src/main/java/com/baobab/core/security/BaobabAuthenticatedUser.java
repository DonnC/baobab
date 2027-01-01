package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.io.Serializable;
import java.security.Principal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

/** Provider-neutral identity. Metadata is public application data, never credentials. */
public record BaobabAuthenticatedUser(String id, String username, String email, String displayName,
                                      String tenantId, Set<String> roles, Map<String, Object> metadata) implements Principal, Serializable {
    public BaobabAuthenticatedUser {
        if (id == null || id.isBlank() || username == null || username.isBlank()
                || tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Identity requires id, username and tenantId");
        }
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        metadata = metadata == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        displayName = displayName == null || displayName.isBlank() ? username : displayName;
    }
    /** Metadata on an identity that came from a Connected App's token: the app's client id, its name and the grant used. */
    public static final String CONNECTED_APP_CLIENT = "connected_app_client", CONNECTED_APP_NAME = "connected_app_name",
            CONNECTED_APP_GRANT = "connected_app_grant";
    /** True on a token that may only read: requests other than GET, HEAD and OPTIONS are refused. */
    public static final String CONNECTED_APP_READ_ONLY = "connected_app_read_only";
    /** The document types a Connected App's token may reach, when the app names some: every other type is closed to it. */
    public static final String CONNECTED_APP_DOCUMENTS = "connected_app_documents";
    /** The grant of a token a Server app got for itself, acting as its service user. */
    public static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";

    /** The Connected App this identity came through, as "Name (client id) · grant"; empty for every other caller. */
    @JsonIgnore
    public Optional<String> connectedApp() {
        Object client = metadata.get(CONNECTED_APP_CLIENT);
        if (client == null) return Optional.empty();
        return Optional.of(metadata.getOrDefault(CONNECTED_APP_NAME, client) + " (" + client + ") · "
                + metadata.getOrDefault(CONNECTED_APP_GRANT, "authorization_code"));
    }

    /** True when a Server app is calling as itself, with its service user. */
    @JsonIgnore
    public boolean isServiceCall() {
        return GRANT_CLIENT_CREDENTIALS.equals(metadata.get(CONNECTED_APP_GRANT));
    }

    /** The document types this token may reach, when its Connected App names some; empty when it isn't limited. */
    @JsonIgnore
    public Optional<Set<String>> connectedAppDocuments() {
        return metadata.get(CONNECTED_APP_DOCUMENTS) instanceof Collection<?> types
                ? Optional.of(types.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet()))
                : Optional.empty();
    }

    /** True when the call came with a Connected App token that may only read. */
    @JsonIgnore
    public boolean isReadOnlyToken() {
        return Boolean.TRUE.equals(metadata.get(CONNECTED_APP_READ_ONLY));
    }

    @Override @JsonIgnore
    public String getName() { return username; }
}
