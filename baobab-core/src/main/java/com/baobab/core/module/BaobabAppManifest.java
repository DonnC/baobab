package com.baobab.core.module;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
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
        @JsonProperty("description") String description,
        /** Where to reach the author; optional for apps made before it was asked for. */
        @JsonProperty("author_email") String authorEmail,
        /**
         * The Baobab version a built app package was made with, written by {@code baobab app build}. Informational:
         * the app installs on later versions too, and the command shows the difference.
         */
        @JsonProperty("baobab_version") @JsonInclude(JsonInclude.Include.NON_NULL) String baobabVersion
) {
    public BaobabAppManifest(String appId, String appName, String appLabel, String packageName, String artifactId,
                             String version, String manifestVersion, List<String> dependencies, boolean installed,
                             boolean enabled, String author, String description) {
        this(appId, appName, appLabel, packageName, artifactId, version, manifestVersion, dependencies, installed,
                enabled, author, description, null);
    }

    public BaobabAppManifest(String appId, String appName, String appLabel, String packageName, String artifactId,
                             String version, String manifestVersion, List<String> dependencies, boolean installed,
                             boolean enabled, String author, String description, String authorEmail) {
        this(appId, appName, appLabel, packageName, artifactId, version, manifestVersion, dependencies, installed,
                enabled, author, description, authorEmail, null);
    }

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
        authorEmail = authorEmail == null || authorEmail.isBlank() ? null : authorEmail.trim();
        baobabVersion = baobabVersion == null || baobabVersion.isBlank() ? null : baobabVersion.trim();
        dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
