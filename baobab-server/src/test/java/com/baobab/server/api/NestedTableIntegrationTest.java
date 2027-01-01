package com.baobab.server.api;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A row type that has a table of its own (made before such types were refused, or shipped in an app) cannot accept rows
 * inside rows: they would not be stored, so the save is refused instead of answering success and dropping them.
 */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NestedTableIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BResourceRegistry registry;

    @BeforeEach
    void define() {
        if (registry.find("NestProbe").isPresent()) return;
        boolean postgres = jdbc.execute((Connection c) -> c.getMetaData().getDatabaseProductName()).toLowerCase(Locale.ROOT).contains("postgres");
        String json = postgres ? "jsonb" : "clob";
        String base = " (id uuid PRIMARY KEY, name varchar(140) NOT NULL, tenant_id varchar(140) NOT NULL, owner varchar(140),"
                + " created_at timestamp with time zone NOT NULL, modified_at timestamp with time zone NOT NULL, created_by varchar(140),"
                + " modified_by varchar(140), docstatus integer NOT NULL, version integer NOT NULL, ";
        String child = "parent_id uuid, parenttype varchar(140), parentfield varchar(140), idx integer, additional_data " + json + " NOT NULL)";
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabNestProbe" + base + "additional_data " + json + " NOT NULL, label varchar(255))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabNestProbeLine" + base + child);
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabNestProbeSub" + base + child);
        registry.register(new BResourceDefinition("NestProbeSub", "Nest Probe Sub", "Test", null, true, "UUID", List.of(
                new BFieldDefinition("s-text", "sub_text", "Sub text", BFieldType.DATA, FieldStorage.JSONB, false, null, false, false))));
        registry.register(new BResourceDefinition("NestProbeLine", "Nest Probe Line", "Test", null, true, "UUID", List.of(
                new BFieldDefinition("l-text", "line_text", "Line text", BFieldType.DATA, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("l-subs", "subs", "Subs", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false, "NestProbeSub"))));
        registry.register(new BResourceDefinition("NestProbe", "Nest Probe", "Test", null, true, "UUID", true, List.of(
                new BFieldDefinition("p-label", "label", "Label", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, true),
                new BFieldDefinition("p-lines", "lines", "Lines", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false, "NestProbeLine"))));
    }

    @Test
    void rowsInsideRowsAreRefusedAndOtherSavesStillWork() throws Exception {
        String refused = send(post("/api/document/NestProbe"),
                "{\"label\":\"P\",\"lines\":[{\"line_text\":\"L1\",\"subs\":[{\"sub_text\":\"S1\"}]}]}", 400);
        assertThat(refused).contains("a table inside table rows is not supported yet");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tabNestProbe", Long.class)).isZero();

        // Rows without inner rows still save, and an empty inner table is fine.
        String id = JsonPath.read(send(post("/api/document/NestProbe"), "{\"label\":\"P\",\"lines\":[{\"line_text\":\"L1\",\"subs\":[]}]}", 201), "$.name");
        send(put("/api/document/NestProbe/" + id), "{\"label\":\"P2\"}", 200);
        String lineId = JsonPath.read(send(get("/api/document/NestProbe/" + id), null, 200), "$.lines[0].id");
        send(put("/api/document/NestProbe/" + id), "{\"lines\":[{\"id\":\"" + lineId + "\",\"line_text\":\"L1\",\"subs\":[{\"sub_text\":\"S9\"}]}]}", 400);
        assertThat((String) JsonPath.read(send(get("/api/document/NestProbe/" + id), null, 200), "$.lines[0].line_text")).isEqualTo("L1");
    }

    private String send(MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }
}
