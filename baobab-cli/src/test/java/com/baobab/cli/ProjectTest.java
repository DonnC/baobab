package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectTest {

    @TempDir
    Path temporary;

    /** A runtime folder with what making a project copies from it. */
    private Path runtime() throws IOException {
        Path home = temporary.resolve("runtime");
        for (String file : RuntimeLayout.MAVEN_WRAPPER) {
            Path copy = home.resolve("maven").resolve(file);
            Files.createDirectories(copy.getParent());
            Files.writeString(copy, "wrapper " + file);
        }
        Path web = home.resolve("packages/web/index.js");
        Files.createDirectories(web.getParent());
        Files.writeString(web, "export {};");
        return home;
    }

    @Test
    void readsThePinAndRefusesAnythingElse() throws IOException {
        Files.writeString(temporary.resolve(Project.FILE), "{\"baobab\": \"0.3.0\"}");
        assertThat(Project.pin(temporary)).isEqualTo("0.3.0");
        Files.writeString(temporary.resolve(Project.FILE), "{\"baobab\": \"latest\"}");
        assertThatThrownBy(() -> Project.pin(temporary)).isInstanceOf(BaobabValidationException.class).hasMessageContaining("{\"baobab\"");
        Files.writeString(temporary.resolve(Project.FILE), "not json");
        assertThatThrownBy(() -> Project.pin(temporary)).isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void makingAProjectWritesThePinTheAppsFolderTheWrapperAndKeepsTheGitignore() throws IOException {
        Path dir = Files.createDirectories(temporary.resolve("project"));
        Files.writeString(dir.resolve(".gitignore"), "target/");
        Project.create(dir, "0.3.0", runtime());
        assertThat(Project.pin(dir)).isEqualTo("0.3.0");
        assertThat(dir.resolve("baobab-apps")).isDirectory();
        assertThat(dir.resolve("mvnw")).isExecutable();
        assertThat(dir.resolve(".mvn/wrapper/maven-wrapper.properties")).exists();
        assertThat(Files.readString(dir.resolve(".gitignore"))).startsWith("target/\n").contains(".baobab/");
        Project.create(dir, "0.3.0", runtime());
        assertThat(Files.readString(dir.resolve(".gitignore")).split("\\.baobab/", -1)).hasSize(2);
    }

    @Test
    void aProjectIsFoundBelowItsFolderAndUsesItsRuntimesPackages() throws IOException {
        Path dir = Files.createDirectories(temporary.resolve("project"));
        Path home = runtime();
        Project.create(dir, "0.3.0", home);
        Workspace workspace = new Workspace(dir, home);
        assertThat(workspace.isProject()).isTrue();
        // Copied into the project, so portals link to the same path on every computer.
        assertThat(workspace.webPackage()).isEqualTo(dir.resolve(".baobab/packages/web"));
        assertThat(workspace.webPackage().resolve("index.js")).exists();
        assertThat(workspace.uiAngularPackage()).isEqualTo(dir.resolve(".baobab/packages/ui-angular"));
        assertThat(workspace.deskBrowser()).isEqualTo(home.resolve("desk/browser"));
    }

    @Test
    void aHandWrittenProjectGetsTheMavenWrapper() throws IOException {
        Path dir = Files.createDirectories(temporary.resolve("project"));
        Files.writeString(dir.resolve(Project.FILE), "{\"baobab\": \"0.3.0\"}");
        Project.withWrapper(dir, runtime());
        assertThat(dir.resolve("mvnw")).isExecutable();
        assertThat(dir.resolve(".mvn/wrapper/maven-wrapper.properties")).exists();
    }

    @Test
    void anAppInAProjectBuildsAgainstThePinnedReleaseOnJitPack() throws IOException {
        Path dir = Files.createDirectories(temporary.resolve("project"));
        Path home = runtime();
        Project.create(dir, "0.3.0", home);
        Path module = new AppTemplate("Expenses", "expenses", "Track expenses", "com.example.expenses", "Expenses",
                "DonnC Lab", "donnclab@gmail.com", List.of()).write(new Workspace(dir, home));
        String pom = Files.readString(module.resolve("pom.xml"));
        assertThat(pom).contains("<groupId>com.github.DonnC.baobab</groupId>", "<version>v0.3.0</version>", "<relativePath/>",
                "https://jitpack.io").doesNotContain("../../pom.xml");
    }

    @Test
    void aChangedPinMovesTheAppsToThatVersion() throws IOException {
        Path dir = Files.createDirectories(temporary.resolve("project"));
        Path home = runtime();
        Project.create(dir, "0.3.0", home);
        Workspace workspace = new Workspace(dir, home);
        Path module = new AppTemplate("Expenses", "expenses", "", "com.example.expenses", "Expenses", "DonnC Lab",
                "donnclab@gmail.com", List.of()).write(workspace);
        Files.writeString(dir.resolve(Project.FILE), "{\"baobab\": \"0.4.0\"}");
        Project.followPin(workspace);
        String pom = Files.readString(module.resolve("pom.xml"));
        assertThat(pom).contains("<version>v0.4.0</version>").doesNotContain("v0.3.0");
        // The app's own version is not the framework's.
        assertThat(pom).contains("<version>0.1.0</version>");
    }

    @Test
    void downloadsARuntimeOnceAndChecksItsChecksum() throws Exception {
        byte[] zip = runtimeZip("baobab-runtime-0.3.0/baobab-server/server.jar", "baobab-runtime-0.3.0/bin/baobab");
        String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip));
        HttpServer server = serve(Map.of("/v0.3.0/baobab-runtime-0.3.0.zip", zip,
                "/v0.3.0/baobab-runtime-0.3.0.zip.sha256", (checksum + "  baobab-runtime-0.3.0.zip\n").getBytes(),
                "/v0.4.0/baobab-runtime-0.4.0.zip", zip,
                "/v0.4.0/baobab-runtime-0.4.0.zip.sha256", "0000  wrong\n".getBytes()));
        try {
            Path home = Project.ensure("0.3.0", temporary.resolve("runtimes"), "http://127.0.0.1:" + server.getAddress().getPort());
            assertThat(home.resolve("baobab-server/server.jar")).exists();
            assertThat(home.resolve("bin/baobab")).isExecutable();
            assertThatThrownBy(() -> Project.ensure("0.4.0", temporary.resolve("runtimes"), "http://127.0.0.1:" + server.getAddress().getPort()))
                    .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("checksum");
            assertThat(temporary.resolve("runtimes/0.4.0")).doesNotExist();
            assertThatThrownBy(() -> Project.ensure("9.9.9", temporary.resolve("runtimes"), "http://127.0.0.1:" + server.getAddress().getPort()))
                    .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("no release 9.9.9");
        } finally {
            server.stop(0);
        }
        try (var left = Files.list(temporary.resolve("runtimes"))) {
            assertThat(left.map(path -> path.getFileName().toString()).toList()).containsExactly("0.3.0");
        }
    }

    @Test
    void refusesADownloadWithAFileOutsideItsFolder() throws IOException {
        Path zip = temporary.resolve("bad.zip");
        Files.write(zip, runtimeZip("baobab-runtime-0.3.0/../../escaped"));
        Path target = Files.createDirectories(temporary.resolve("unpacked"));
        assertThatThrownBy(() -> Project.unzip(zip, target)).hasMessageContaining("outside its folder");
        assertThat(temporary.resolve("escaped")).doesNotExist();
    }

    private static byte[] runtimeZip(String... files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String file : files) {
                zip.putNextEntry(new ZipEntry(file));
                zip.write(file.getBytes());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static HttpServer serve(Map<String, byte[]> files) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = files.get(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.start();
        return server;
    }
}
