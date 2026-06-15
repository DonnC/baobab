package com.baobab.core.module;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Objects;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BaobabAppManifest(
        @JsonProperty("app_id") String appId,
        @JsonProperty("app_name") String appName,
        @JsonProperty("app_label") String appLabel,
        @JsonProperty("package_name") String packageName,
        @JsonProperty("artifact_id") String artifactId,
        @JsonProperty("version") String version,
        @JsonProperty("manifest_version") String manifestVersion,
        @JsonProperty("dependencies") List<String> dependencies,
        @JsonProperty("installed") boolean installed,
        @JsonProperty("enabled") boolean enabled,
        @JsonProperty("author") String author,
        @JsonProperty("description") String description
) {
    public BaobabAppManifest {
        appId = requireText(appId, "app_id");
        appName = requireText(appName, "app_name");
        appLabel = requireText(appLabel, "app_label");
        packageName = requireText(packageName, "package_name");
        artifactId = requireText(artifactId, "artifact_id");
        version = requireText(version, "version");
        manifestVersion = requireText(manifestVersion, "manifest_version");
        author = requireText(author, "author");
        description = requireText(description, "description");
        dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
