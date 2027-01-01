package com.baobab.server.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** App code stores its own files through Baobab.files(): in a folder, from a stream, attached to a record. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabFilesIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mvc;
    @Autowired private BaobabSecurityService security;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void appCodeStoresFilesInFoldersAndOnRecords() throws Exception {
        Path made = Files.createTempFile("statement", ".csv");
        Files.writeString(made, "account,balance\nA-1,10\n");
        String folder = "statements/2026-12/" + UUID.randomUUID().toString().substring(0, 6);

        // In a folder that did not exist; private to the person who made it, who can open it.
        BaobabFiles.Stored statement = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("statement.csv", made, BaobabFiles.Options.in(folder)));
        assertThat(statement.folder()).isEqualTo(folder);
        assertThat(statement.contentType()).isEqualTo("text/csv");
        assertThat(statement.size()).isEqualTo(Files.size(made));
        assertThat(security.callAsUser(TENANT, ADMIN, () -> Baobab.get("File", statement.id()).orElseThrow().fieldValue("folder_path"))).isEqualTo(folder);
        String body = mvc.perform(get("/api/core/files/" + statement.id() + "/content").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("A-1,10");

        // From a stream, attached to a record the caller may change.
        String role = "Statement readers " + UUID.randomUUID().toString().substring(0, 6);
        mvc.perform(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + role + "\"}")
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN)).andExpect(status().isCreated());
        BaobabFiles.Stored attached = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("note.txt",
                new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)), BaobabFiles.Options.in("notes").attachTo("Role", role)));
        assertThat(jdbc.queryForObject("SELECT attached_to_type FROM " + BaobabSqlDialect.H2.tableName("tabFile") + " WHERE id = ?", String.class, UUID.fromString(attached.id()))).isEqualTo("Role");

        // Stored again with replacing(): one copy stays, the new one; another name on the record is kept.
        String table = BaobabSqlDialect.H2.tableName("tabFile");
        String countSql = "SELECT COUNT(*) FROM " + table + " WHERE attached_to_type = 'Role' AND file_name = 'note.txt' AND attached_to_id = ?";
        String roleId = jdbc.queryForObject("SELECT attached_to_id FROM " + table + " WHERE id = ?", String.class, UUID.fromString(attached.id()));
        security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("note.txt", new ByteArrayInputStream("again".getBytes(StandardCharsets.UTF_8)),
                BaobabFiles.Options.in("notes").attachTo("Role", role)));
        assertThat(jdbc.queryForObject(countSql, Long.class, roleId)).isEqualTo(2L);
        BaobabFiles.Stored latest = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("note.txt",
                new ByteArrayInputStream("latest".getBytes(StandardCharsets.UTF_8)), BaobabFiles.Options.in("notes").attachTo("Role", role).replacing()));
        assertThat(jdbc.queryForList("SELECT CAST(id AS VARCHAR) FROM " + table + " WHERE attached_to_type = 'Role' AND file_name = 'note.txt' AND attached_to_id = ?",
                String.class, roleId)).containsExactly(latest.id());
        assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("x.txt", made, BaobabFiles.Options.in("notes").replacing())))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("record it is attached to");

        // Someone who may not change the record can't attach to it; a bad folder is refused before anything is stored.
        String reader = "reader-" + UUID.randomUUID().toString().substring(0, 6) + "@example.org";
        mvc.perform(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + reader + "\", \"first_name\": \"Reader\"}")
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN)).andExpect(status().isCreated());
        assertThatThrownBy(() -> security.callAsUser(TENANT, reader, () -> Baobab.files().store("x.txt", made, BaobabFiles.Options.in("notes").attachTo("Role", role))))
                .isInstanceOfAny(BaobabPermissionDeniedException.class, BaobabValidationException.class);
        assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().store("x.txt", made, BaobabFiles.Options.in("../outside"))))
                .isInstanceOf(BaobabValidationException.class);

        // Opened from Java with the same check as Desk: the maker reads it; someone else finds nothing there.
        try (BaobabFiles.Opened opened = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().open(statement.id()))) {
            assertThat(opened.name()).isEqualTo("statement.csv");
            assertThat(opened.size()).isEqualTo(Files.size(made));
            assertThat(new String(opened.content().readAllBytes(), StandardCharsets.UTF_8)).contains("A-1,10");
        }
        assertThatThrownBy(() -> security.callAsUser(TENANT, reader, () -> Baobab.files().open(statement.id())))
                .isInstanceOf(BaobabNotFoundException.class);
        assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().open(UUID.randomUUID().toString())))
                .isInstanceOf(BaobabNotFoundException.class);
    }

    @Test
    void filesAreFetchedFromOtherSystemsWithinLimits() throws Exception {
        byte[] pdf = "%PDF-1.7 statement".getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/files/statement.pdf", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, pdf.length);
            exchange.getResponseBody().write(pdf);
            exchange.close();
        });
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/named");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/named", exchange -> {
            exchange.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"january.pdf\"");
            exchange.sendResponseHeaders(200, pdf.length);
            exchange.getResponseBody().write(pdf);
            exchange.close();
        });
        server.createContext("/endless", exchange -> {
            exchange.sendResponseHeaders(200, 0); // no length given: only the running count stops it
            try (var out = exchange.getResponseBody()) {
                for (int i = 0; i < 64; i++) out.write(new byte[1024]);
            } catch (IOException clientStopped) {
                // The fetch stops reading once it passes its cap.
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            // A local test server is on a private network, so it must be allowed.
            BaobabFiles.Stored fetched = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch(
                    BaobabFiles.Fetch.from(base + "/files/statement.pdf").allowPrivateNetwork(), BaobabFiles.Options.in("statements")));
            assertThat(fetched.name()).isEqualTo("statement.pdf");
            assertThat(fetched.contentType()).isEqualTo("application/pdf");
            assertThat(fetched.size()).isEqualTo(pdf.length);
            try (BaobabFiles.Opened opened = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().open(fetched.id()))) {
                assertThat(opened.content().readAllBytes()).isEqualTo(pdf);
            }

            // A redirect is followed and the answer's own name is used.
            BaobabFiles.Stored named = security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch(
                    BaobabFiles.Fetch.from(base + "/moved").allowPrivateNetwork(), BaobabFiles.Options.in("statements")));
            assertThat(named.name()).isEqualTo("january.pdf");

            // Limits: private addresses unless allowed, only http and https, and a size cap even without a length.
            assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch(base + "/files/statement.pdf", BaobabFiles.Options.none())))
                    .isInstanceOf(BaobabValidationException.class).hasMessageContaining("private network");
            assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch("file:///etc/hosts", BaobabFiles.Options.none())))
                    .isInstanceOf(BaobabValidationException.class).hasMessageContaining("http and https");
            assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch(
                    BaobabFiles.Fetch.from(base + "/endless").allowPrivateNetwork().maxBytes(8 * 1024), BaobabFiles.Options.none())))
                    .isInstanceOf(BaobabValidationException.class).hasMessageContaining("larger than");
            assertThatThrownBy(() -> security.callAsUser(TENANT, ADMIN, () -> Baobab.files().fetch(
                    BaobabFiles.Fetch.from(base + "/files/statement.pdf").allowPrivateNetwork().maxBytes(4), BaobabFiles.Options.none())))
                    .isInstanceOf(BaobabValidationException.class).hasMessageContaining("larger than");
        } finally {
            server.stop(0);
        }
    }
}
