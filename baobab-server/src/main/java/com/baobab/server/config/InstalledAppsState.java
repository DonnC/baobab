package com.baobab.server.config;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record InstalledAppsState(
        @JsonProperty("version") int version,
        @JsonProperty("apps") List<InstalledAppEntry> apps) {

    public InstalledAppsState {
        apps = apps == null ? List.of() : List.copyOf(apps);
    }

    public record InstalledAppEntry(
            @JsonProperty("app_id") String appId,
            @JsonProperty("artifact_id") String artifactId,
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("installed") boolean installed,
            @JsonProperty("install_order") int installOrder) {
    }
}
