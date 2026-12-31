package com.baobab.server.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import java.io.ByteArrayInputStream;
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
        assertThat(jdbc.queryForObject("SELECT attached_to_type FROM " + com.baobab.core.persistence.BaobabSqlDialect.H2.tableName("tabFile") + " WHERE id = ?", String.class, UUID.fromString(attached.id()))).isEqualTo("Role");

        // Stored again with replacing(): one copy stays, the new one; another name on the record is kept.
        String table = com.baobab.core.persistence.BaobabSqlDialect.H2.tableName("tabFile");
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
    }
}
