package com.baobab.server.api;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Files stay inside their tenant and behind the permissions of the record they belong to. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabTenantIsolationIntegrationTest {

    private static final String ALPHA = "tenant-alpha";
    private static final String DEVELOPER = BaobabSecurityService.DEVELOPER_EMAIL;
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;

    @Test
    void privateFilesAreReadableOnlyWithTheirRecordsPermissionInTheirOwnTenant() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String fileId = upload(DEVELOPER, ALPHA, "Task").andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString().transform(body -> JsonPath.<String>read(body, "$.fileId"));
        String task = JsonPath.read(as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("""
                {"__baobab_attachment_draft_id": "isolation-%s", "subject": "Quarter close"}
                """.formatted(suffix)), DEVELOPER, ALPHA).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.name");
        String attached = upload(DEVELOPER, ALPHA, "Task", "isolation-" + suffix, task)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()
                .transform(body -> JsonPath.<String>read(body, "$.fileId"));

        as(get("/api/core/files/" + attached + "/content"), DEVELOPER, ALPHA).andExpect(status().isOk());
        // Another tenant cannot reach it, even as its administrator.
        as(get("/api/core/files/" + attached + "/content"), ADMIN, "default").andExpect(status().isNotFound());
        as(get("/api/core/files/" + attached), ADMIN, "default").andExpect(status().isNotFound());

        // Inside the tenant, someone who may not read tasks cannot read their files, or attach new ones.
        String outsider = userWithoutTaskAccess(suffix);
        as(get("/api/core/files/" + attached + "/download"), outsider, ALPHA).andExpect(status().isNotFound());
        as(get("/api/core/files/" + fileId), outsider, ALPHA).andExpect(status().isNotFound());
        upload(outsider, ALPHA, "Task").andExpect(status().isForbidden());
    }

    private String userWithoutTaskAccess(String suffix) throws Exception {
        String roleId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"No Tasks " + suffix + "\"}"), ADMIN, ALPHA)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String email = "outsider-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + email + "\", \"first_name\": \"Outsider\", \"primary_role\": \"" + roleId + "\"}"),
                ADMIN, ALPHA).andExpect(status().isCreated());
        return email;
    }

    private ResultActions upload(String actor, String tenant, String documentType) throws Exception {
        return upload(actor, tenant, documentType, "draft-" + UUID.randomUUID(), null);
    }

    private ResultActions upload(String actor, String tenant, String documentType, String draft, String documentName)
            throws Exception {
        var request = multipart("/api/core/files/upload")
                .file(new MockMultipartFile("file", "ledger.txt", "text/plain", "ledger".getBytes(StandardCharsets.UTF_8)))
                .param("documentType", documentType)
                .param("attachmentDraftId", draft)
                .param("isPrivate", "true");
        if (documentName != null) {
            request.param("documentId", documentName);
        }
        return as(request, actor, tenant);
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor, String tenant) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", tenant).header("X-Baobab-Actor", actor));
    }
}
