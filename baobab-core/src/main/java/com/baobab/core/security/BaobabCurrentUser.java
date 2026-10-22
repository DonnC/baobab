package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record BaobabCurrentUser(
        @JsonProperty("actor") String actor,
        @JsonProperty("email") String email,
        @JsonProperty("display_name") String displayName,
        @JsonProperty("enabled") boolean enabled,
        @JsonProperty("status") String status,
        @JsonProperty("roles") List<String> roles,
        @JsonProperty("primary_role") String primaryRole) {
}
