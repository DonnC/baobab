package com.baobab.server.branding;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Assertions;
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

import java.util.UUID;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.branding.product-name=Harbour",
        "baobab.branding.brand-color=#16895a",
        "baobab.branding.support-url=https://help.example.org"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
/** Each workspace may override the site's branding once, with values safe to show on the sign-in page. */
class BrandingIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String WORKSPACE = "tenant-alpha";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0};

    @Autowired private MockMvc mvc;

    @Test
    void theSiteSettingsApplyUntilAWorkspaceHasItsOwn() throws Exception {
        mvc.perform(get("/api/branding").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=60, private"))
                .andExpect(jsonPath("$.productName").value("Harbour"))
                .andExpect(jsonPath("$.brandColor").value("#16895A"))
                .andExpect(jsonPath("$.supportUrl").value("https://help.example.org"))
                .andExpect(jsonPath("$.showPoweredBy").value(true))
                .andExpect(jsonPath("$.logoUrl").doesNotExist());
    }

    @Test
    void aWorkspaceRecordOverridesTheSiteForItsOwnUsers() throws Exception {
        String logo = upload(false);
        String created = as(post("/api/document/Branding").contentType(MediaType.APPLICATION_JSON).content("""
                {"name": "Anything", "product_name": "Tidewater", "brand_color": "#1d4ed8",
                 "show_powered_by": false, "logo": {"fileId": "%s"}}
                """.formatted(logo))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Assertions.assertEquals("Branding", JsonPath.read(created, "$.name"));

        as(get("/api/branding"))
                .andExpect(jsonPath("$.productName").value("Tidewater"))
                .andExpect(jsonPath("$.brandColor").value("#1D4ED8"))
                .andExpect(jsonPath("$.supportUrl").value("https://help.example.org"))
                .andExpect(jsonPath("$.showPoweredBy").value(false))
                .andExpect(jsonPath("$.logoUrl", startsWith("/")));
        mvc.perform(get("/api/branding").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN))
                .andExpect(jsonPath("$.productName").value("Harbour"));

        // One record per workspace.
        as(post("/api/document/Branding").contentType(MediaType.APPLICATION_JSON).content("{\"product_name\": \"Again\"}"))
                .andExpect(status().is4xxClientError());

        // Switched off, the workspace shows the site's look and keeps its values for later.
        as(put("/api/document/Branding/Branding").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\": false}"))
                .andExpect(status().isOk());
        as(get("/api/branding"))
                .andExpect(jsonPath("$.productName").value("Harbour"))
                .andExpect(jsonPath("$.showPoweredBy").value(true));
        as(get("/api/document/Branding/Branding")).andExpect(jsonPath("$.product_name").value("Tidewater"));
    }

    @Test
    void unsafeValuesAreRefused() throws Exception {
        refused("{\"brand_color\": \"red; background:url(x)\"}");
        refused("{\"support_url\": \"javascript:alert(1)\"}");
        refused("{\"logo\": {\"fileId\": \"" + upload(true) + "\"}}");
        refused("{\"favicon\": \"https://elsewhere.example.org/icon.png\"}");
    }

    private void refused(String body) throws Exception {
        as(post("/api/document/Branding").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    private String upload(boolean isPrivate) throws Exception {
        String body = as(multipart("/api/core/files/upload")
                .file(new MockMultipartFile("file", "logo.png", "image/png", PNG))
                .param("documentType", "Branding")
                .param("attachmentDraftId", "branding-" + UUID.randomUUID())
                .param("isPrivate", String.valueOf(isPrivate)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.fileId");
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", WORKSPACE).header("X-Baobab-Actor", ADMIN));
    }
}
