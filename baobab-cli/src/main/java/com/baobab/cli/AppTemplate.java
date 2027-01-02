package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** The files of a new app: its manifest, Maven project, package folders and git repository. */
record AppTemplate(String name, String slug, String description, String javaPackage, String appLabel, String author,
                   String email, List<BaobabAppManifest> needs) {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");

    AppTemplate {
        description = description.strip();
        javaPackage = javaPackage.strip();
        author = author.strip();
        email = email.strip();
        if (!PACKAGE.matcher(javaPackage).matches()) {
            throw new BaobabValidationException("The Java package must look like com.example.visits, not " + javaPackage + ".");
        }
        if (author.isEmpty() || author.equalsIgnoreCase("unknown")) throw new BaobabValidationException("The app needs an author: pass --author.");
        if (!EMAIL.matcher(email).matches()) throw new BaobabValidationException("The author email is not valid: " + (email.isEmpty() ? "empty" : email) + ". Pass --email.");
    }

    static String slug(String name) {
        String slug = name.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.isEmpty() || !Character.isLetter(slug.charAt(0))) {
            throw new BaobabValidationException("The app name must start with a letter, such as \"Customer Visits\".");
        }
        return slug;
    }

    String artifactId() {
        return "baobab-" + slug;
    }

    Path write(Workspace workspace) {
        Path module = workspace.apps().resolve(artifactId());
        if (Files.exists(module)) throw new BaobabValidationException("There is already an app in " + module + ".");
        String folder = javaPackage.replace('.', '/');
        write(module.resolve("pom.xml"), pom(workspace));
        write(Apps.manifestPath(module), BaobabJsonUtils.toPrettyJson(manifest()) + "\n");
        write(module.resolve("README.md"), "# " + appLabel + "\n\n" + description + "\n\n"
                + "- Documents: `src/main/java/" + folder + "/document`\n"
                + "- Services and hooks: `src/main/java/" + folder + "/service`\n"
                + "- Document definitions: `src/main/resources/baobab/metadata`\n"
                + "- App details: `src/main/resources/baobab-app.json`\n"
                + "- Tests: `src/test/java/" + folder + "` run against a real Baobab server with `@BaobabAppTest`\n");
        write(module.resolve("src/main/resources/baobab/metadata/.gitkeep"), "");
        // Empty until the first document is made; the form builder and `baobab document import` write into them.
        write(module.resolve("src/main/java/" + folder + "/document/.gitkeep"), "");
        write(module.resolve("src/main/java/" + folder + "/service/.gitkeep"), "");
        write(module.resolve("src/test/java/" + folder + "/AppStartsTest.java"), """
                package %s;

                import com.baobab.test.BaobabAppTest;
                import com.baobab.test.BaobabTestClient;
                import org.junit.jupiter.api.Test;
                import org.springframework.beans.factory.annotation.Autowired;

                import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

                /** Starts a real Baobab server with this app on an in-memory database. Add your own tests next to it. */
                @BaobabAppTest
                class AppStartsTest {
                    @Autowired private BaobabTestClient client;

                    @Test
                    void theServerStartsWithThisApp() throws Exception {
                        client.asAdmin().get("/api/document/User?limit=1").andExpect(status().isOk());
                    }
                }
                """.formatted(javaPackage));
        write(module.resolve(".gitignore"), "target/\nnode_modules/\n.angular/\ndist/\n.env*\n");
        // Each app is its own repository; the framework clone ignores baobab-apps/.
        Shell.output("git", "init", "--quiet", "--initial-branch=main", module.toString());
        return module;
    }

    private Map<String, Object> manifest() {
        List<String> dependencies = new ArrayList<>(List.of("baobab-core"));
        needs.forEach(app -> dependencies.add(app.appId() + " >=" + app.version()));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("app_id", slug);
        manifest.put("app_name", artifactId());
        manifest.put("app_label", appLabel);
        manifest.put("package_name", javaPackage);
        manifest.put("artifact_id", artifactId());
        manifest.put("version", "0.1.0");
        manifest.put("manifest_version", "1");
        manifest.put("dependencies", dependencies);
        manifest.put("installed", true);
        manifest.put("enabled", true);
        manifest.put("author", author);
        manifest.put("author_email", email);
        manifest.put("description", description);
        return manifest;
    }

    private String pom(Workspace workspace) {
        String frameworkVersion = workspace.frameworkVersion();
        // In a clone the app builds against the framework's source; in a project against the pinned release on JitPack.
        String group = workspace.isProject() ? "com.github.DonnC.baobab" : "com.baobab";
        String version = workspace.isProject() ? "v" + frameworkVersion : frameworkVersion;
        String parentPath = workspace.isProject() ? "<relativePath/>" : "<relativePath>../../pom.xml</relativePath>";
        String own = workspace.isProject() ? "\n    <groupId>com.baobab</groupId>" : "";
        String repositories = workspace.isProject() ? """

                    <repositories>
                        <repository>
                            <id>jitpack</id>
                            <url>https://jitpack.io</url>
                        </repository>
                    </repositories>
                """ : "";
        StringBuilder apps = new StringBuilder();
        for (BaobabAppManifest app : needs) {
            // Apps this one builds on are supplied at run time by their own install.
            apps.append("""
                            <dependency>
                                <groupId>com.baobab</groupId>
                                <artifactId>%s</artifactId>
                                <version>%s</version>
                                <scope>provided</scope>
                            </dependency>
                    """.formatted(app.artifactId(), app.version()));
        }
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                    <modelVersion>4.0.0</modelVersion>

                    <parent>
                        <groupId>%s</groupId>
                        <artifactId>baobab-parent</artifactId>
                        <version>%s</version>
                        %s
                    </parent>
                %s
                    <artifactId>%s</artifactId>
                    <version>0.1.0</version>
                    <name>%s</name>
                %s
                    <dependencies>
                        <dependency>
                            <groupId>%s</groupId>
                            <artifactId>baobab-core</artifactId>
                            <version>%s</version>
                            <!-- The Baobab server supplies it at run time. -->
                            <scope>provided</scope>
                        </dependency>
                        <dependency>
                            <!-- Your own @RestController classes; the Baobab server supplies Spring MVC at run time. -->
                            <groupId>org.springframework</groupId>
                            <artifactId>spring-web</artifactId>
                            <scope>provided</scope>
                        </dependency>
                        <dependency>
                            <groupId>org.projectlombok</groupId>
                            <artifactId>lombok</artifactId>
                            <version>${lombok.version}</version>
                            <scope>provided</scope>
                        </dependency>
                %s        <dependency>
                            <!-- Tests against a real Baobab server on an in-memory database: @BaobabAppTest. -->
                            <groupId>%s</groupId>
                            <artifactId>baobab-test</artifactId>
                            <version>%s</version>
                            <scope>test</scope>
                        </dependency>
                    </dependencies>
                </project>
                """.formatted(group, version, parentPath, own, artifactId(), artifactId(), repositories, group, version, apps, group, version);
    }

    private static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
