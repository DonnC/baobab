package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A list of apps that can be installed by name: {@code baobab app install expenses} or {@code expenses@1.2.0}. A
 * catalog is a JSON file at a URL or a path, chosen with {@code --catalog} or {@code BAOBAB_APP_CATALOG}; Baobab's
 * own lists the apps it ships. Each version names where its code is: a git repository and tag (and the app's folder
 * inside it), or a release zip with its SHA-256.
 *
 * <pre>{@code
 * {"apps": [{"name": "expenses", "label": "Expenses", "description": "Claims and their approval", "author": "Team",
 *   "versions": [{"version": "1.2.0", "git": "https://github.com/team/baobab-expenses.git", "tag": "v1.2.0",
 *                 "baobab": "0.3.0"},
 *                {"version": "1.1.0", "zip": "https://example.com/expenses-1.1.0.zip", "sha256": "…"}]}]}
 * }</pre>
 */
record AppCatalog(List<Entry> apps) {

    static final String DEFAULT = "https://raw.githubusercontent.com/DonnC/baobab/main/catalog/apps.json";
    static final long MAX_BYTES = 1_000_000;
    private static final Pattern NAMED = Pattern.compile("^([a-z][a-z0-9-]*)(?:@([0-9A-Za-z.+-]+))?$");

    record Entry(String name, String label, String description, String author, List<Release> versions) {
        Entry {
            versions = versions == null ? List.of() : versions;
        }

        Optional<Release> latest() {
            return versions.stream().max(Comparator.comparing(Release::version, AppCatalog::compareVersions));
        }
    }

    /** One version: {@code git} and {@code tag} (with {@code path} inside the repository), or {@code zip} and {@code sha256}. */
    record Release(String version, String git, String tag, String path, String zip, String sha256, String baobab) {
    }

    /** Name and version from {@code name} or {@code name@version}; empty when the text isn't one. */
    static Optional<String[]> named(String source) {
        var matcher = NAMED.matcher(source == null ? "" : source.strip());
        return matcher.matches() ? Optional.of(new String[] {matcher.group(1), matcher.group(2)}) : Optional.empty();
    }

    static String location(String chosen) {
        if (chosen != null && !chosen.isBlank()) return chosen.strip();
        String env = System.getenv("BAOBAB_APP_CATALOG");
        return env == null || env.isBlank() ? DEFAULT : env.strip();
    }

    static AppCatalog load(String location) {
        String text;
        try {
            if (location.startsWith("https://") || location.startsWith("http://")) {
                HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                        .followRedirects(HttpClient.Redirect.NORMAL).build();
                HttpResponse<InputStream> response = client.send(HttpRequest.newBuilder(URI.create(location))
                        .timeout(Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() != 200) {
                    throw new BaobabConfigurationException("The app catalog at " + location + " answered " + response.statusCode() + ".");
                }
                try (InputStream in = response.body()) {
                    text = new String(in.readNBytes((int) MAX_BYTES + 1), StandardCharsets.UTF_8);
                }
            } else {
                Path file = Path.of(location);
                if (Files.size(file) > MAX_BYTES) throw new BaobabValidationException("The app catalog " + file + " is over 1 MB.");
                text = Files.readString(file);
            }
        } catch (IOException error) {
            throw new BaobabConfigurationException("Could not read the app catalog at " + location + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Reading the app catalog was interrupted.", interrupted);
        }
        if (text.length() > MAX_BYTES) throw new BaobabValidationException("The app catalog at " + location + " is over 1 MB.");
        try {
            AppCatalog catalog = BaobabJsonUtils.fromJson(text, AppCatalog.class);
            return catalog.apps() == null ? new AppCatalog(List.of()) : catalog;
        } catch (RuntimeException invalid) {
            throw new BaobabValidationException("The app catalog at " + location + " is not valid: " + invalid.getMessage());
        }
    }

    /** The release of {@code name} at {@code version}, or its latest when no version is given. */
    Release find(String name, String version) {
        Entry entry = apps.stream().filter(app -> name.equals(app.name())).findFirst()
                .orElseThrow(() -> new BaobabValidationException("There is no app named " + name + " in the catalog. See baobab app list --catalog."));
        if (version == null) {
            return entry.latest().orElseThrow(() -> new BaobabValidationException(name + " has no versions in the catalog."));
        }
        return entry.versions().stream().filter(release -> version.equals(release.version())).findFirst()
                .orElseThrow(() -> new BaobabValidationException(name + " has no version " + version + " in the catalog. It has: "
                        + String.join(", ", entry.versions().stream().map(Release::version).toList()) + "."));
    }

    /** Compares dotted versions number by number (1.10.0 after 1.9.2); text parts compare as text. */
    static int compareVersions(String left, String right) {
        String[] a = left == null ? new String[0] : left.split("[.+-]");
        String[] b = right == null ? new String[0] : right.split("[.+-]");
        for (int index = 0; index < Math.max(a.length, b.length); index++) {
            String x = index < a.length ? a[index] : "0";
            String y = index < b.length ? b[index] : "0";
            int compared = x.matches("\\d+") && y.matches("\\d+")
                    ? Long.compare(Long.parseLong(x), Long.parseLong(y)) : x.compareTo(y);
            if (compared != 0) return compared;
        }
        return 0;
    }
}
