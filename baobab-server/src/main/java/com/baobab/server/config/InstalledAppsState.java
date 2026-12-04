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
            @JsonProperty("install_order") int installOrder,
            // Set when someone asked for the app's sample records; the server loads them once per workspace.
            @JsonProperty("sample_data") boolean sampleData) {

        public InstalledAppEntry(String appId, String artifactId, boolean enabled, boolean installed, int installOrder) {
            this(appId, artifactId, enabled, installed, installOrder, false);
        }
    }
}
