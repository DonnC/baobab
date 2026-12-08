package com.baobab.server.branding;

import com.baobab.core.document.Branding;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The sign-in page shows the site's workspace branding; a visitor cannot ask for another workspace's. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.security.development-actor-auth-enabled=false",
        "baobab.branding.product-name=Harbour"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BrandingSignedOutTest {

    @Autowired private MockMvc mvc;
    @Autowired private BrandingService branding;
    @Autowired private BaobabDB database;

    @Test
    void visitorsSeeOnlyTheSiteWorkspaceBranding() throws Exception {
        save("tenant-alpha", "Tidewater");
        // Straight from the table, past the document cache: what a restarted server would read.
        Branding stored = TenantContext.callAs(TenantContext.system("tenant-alpha"), () -> database.get(Branding.class, BrandingService.NAME));
        assertEquals("Tidewater", stored.getProductName());
        mvc.perform(get("/api/branding")).andExpect(status().isOk()).andExpect(jsonPath("$.productName").value("Harbour"));
        mvc.perform(get("/api/branding").header(BaobabConstants.HEADER_TENANT, "tenant-alpha"))
                .andExpect(jsonPath("$.productName").value("Harbour"));
        mvc.perform(get("/api/branding").param(BaobabConstants.FileStorage.QUERY_PARAM_TENANT, "tenant-alpha"))
                .andExpect(jsonPath("$.productName").value("Harbour"));

        save(BaobabConstants.DEFAULT_TENANT, "Northwind Desk");
        mvc.perform(get("/api/branding")).andExpect(jsonPath("$.productName").value("Northwind Desk"));
    }

    private void save(String workspace, String productName) {
        Branding record = new Branding();
        record.setProductName(productName);
        TenantContext.callAs(TenantContext.system(workspace), () -> branding.insert(BaobabConstants.Resources.BRANDING, record));
    }
}
