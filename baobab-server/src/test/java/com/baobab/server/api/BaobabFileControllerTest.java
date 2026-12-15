package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabFileControllerTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM tabFile");
        jdbcTemplate.execute("DELETE FROM tabTimesheet");
        jdbcTemplate.execute("DELETE FROM tabSubTaskItem");
        jdbcTemplate.execute("DELETE FROM tabProject");
        jdbcTemplate.execute("DELETE FROM tabTask");
    }

    @Test
    void uploadedFileOwnerIsTheCanonicalActorNotADisplayName() throws Exception {
        var file = new MockMultipartFile("file", "ownership.txt", "text/plain", "synthetic".getBytes(StandardCharsets.UTF_8));
        String json = mockMvc.perform(multipart("/api/core/files/upload").file(file)
                .header("X-Baobab-Tenant",TENANT).header("X-Baobab-Actor",ACTOR)
                .param("documentType","File").param("isPrivate","true"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build().readTree(json).get("fileId").asString("");
        org.junit.jupiter.api.Assertions.assertEquals(ACTOR,jdbcTemplate.queryForObject("SELECT owner FROM tabFile WHERE id=?",String.class,UUID.fromString(id)));
    }

    @Test
    void shouldPrefixPrivateAndPublicMediaUrlsWithServletContext() throws Exception {
        for (boolean privateFile : new boolean[] { true, false }) {
            var file = new MockMultipartFile("file", "prefix.txt", "text/plain", "prefix media".getBytes(StandardCharsets.UTF_8));
            mockMvc.perform(multipart("/baobab/api/core/files/upload").file(file).contextPath("/baobab")
                    .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                    .param("documentType", "Task").param("attachmentDraftId", "prefix-test")
                    .param("isPrivate", Boolean.toString(privateFile)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url", containsString(privateFile ? "/baobab/api/core/files/" : "/baobab/files/public/")))
                .andExpect(jsonPath("$.downloadUrl", containsString("/baobab/api/core/files/")));
        }
    }

    @Test
    void shouldUploadAgainstDraftAndRebindAfterDocumentSave() throws Exception {
        MockMultipartFile attachment = new MockMultipartFile(
                "file",
                "evidence.txt",
                "text/plain",
                "branch reconciliation".getBytes(StandardCharsets.UTF_8));

        String uploadResponse = mockMvc.perform(multipart("/api/core/files/upload")
                        .file(attachment)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "Task")
                        .param("attachmentDraftId", "draft-task-001")
                        .param("isPrivate", "true"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("evidence.txt"))
                .andExpect(jsonPath("$.fileId", matchesPattern("[0-9a-fA-F-]{36}")))
                .andExpect(jsonPath("$.url", containsString("/api/core/files/")))
                .andExpect(jsonPath("$.url", containsString("?tenant=tenant-alpha")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String fileId = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.fileId");

        String saveResponse = mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "__baobab_attachment_draft_id": "draft-task-001",
                                  "subject": "Investigate exception queue",
                                  "status": "Open",
                                  "priority": "High"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id", matchesPattern("[0-9a-fA-F-]{36}")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String savedDocumentId = com.jayway.jsonpath.JsonPath.read(saveResponse, "$.id");

        String attachedToId = jdbcTemplate.queryForObject(
                "SELECT attached_to_id FROM tabFile WHERE id = ?",
                String.class,
                UUID.fromString(fileId));
        org.junit.jupiter.api.Assertions.assertEquals(savedDocumentId, attachedToId);

        mockMvc.perform(get("/api/core/files/{fileId}", fileId)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.attached_to_id").value(savedDocumentId));

        mockMvc.perform(get("/api/core/files/{fileId}/content", fileId)
                        .param("tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(content().string("branch reconciliation"));
        // Private content needs a caller who may read the task, not just any request.
        mockMvc.perform(get("/api/core/files/{fileId}/content", fileId)
                        .param("tenant", "tenant-alpha"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldExposePublicFileThroughShareableRoute() throws Exception {
        MockMultipartFile attachment = new MockMultipartFile(
                "file",
                "public-note.txt",
                "text/plain",
                "public bulletin".getBytes(StandardCharsets.UTF_8));

        String uploadResponse = mockMvc.perform(multipart("/api/core/files/upload")
                        .file(attachment)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "Task")
                        .param("attachmentDraftId", "draft-task-public")
                        .param("isPrivate", "false"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url", containsString("/files/public/tenant-alpha/")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String fileId = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.fileId");
        String publicUrl = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.url");
        String relativePath = publicUrl.replace("http://localhost", "");

        mockMvc.perform(get(relativePath))
                .andExpect(status().isOk())
                .andExpect(content().string("public bulletin"));

        mockMvc.perform(get("/api/core/files/{fileId}/download", fileId)
                        .param("tenant", "tenant-alpha"))
                .andExpect(status().isOk())
                .andExpect(content().string("public bulletin"));
    }

    @Test
    void shouldUploadStandaloneFileWithoutDocumentReference() throws Exception {
        MockMultipartFile attachment = new MockMultipartFile(
                "file",
                "workspace-note.txt",
                "text/plain",
                "standalone file".getBytes(StandardCharsets.UTF_8));

        String uploadResponse = mockMvc.perform(multipart("/api/core/files/upload")
                        .file(attachment)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "File")
                        .param("folderPath", "/workspace")
                        .param("isPrivate", "true"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("workspace-note.txt"))
                .andExpect(jsonPath("$.metadata.attached_to_type").value("File"))
                .andExpect(jsonPath("$.metadata.folder_path").value("/workspace"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String fileId = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.fileId");
        String attachedToId = jdbcTemplate.queryForObject(
                "SELECT attached_to_id FROM tabFile WHERE id = ?",
                String.class,
                UUID.fromString(fileId));
        org.junit.jupiter.api.Assertions.assertEquals(fileId, attachedToId);
    }
}
