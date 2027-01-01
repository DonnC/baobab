package com.baobab.server.settings;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabMaintenanceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** System Settings tighten the server's limits per workspace, set its regional formats and can pause changes. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
// A fresh context, so Baobab's static calls (Baobab.settings() in the framework itself) reach this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class SystemSettingsIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final TenantExecution MANAGER = new TenantExecution("default", ADMIN, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true);
    private static final TenantExecution CLERK = new TenantExecution("default", "clerk@example.com", Set.of("Employee"), false);
    private static final List<String> FIELDS = List.of("time_zone", "date_format", "currency", "currency_precision", "idle_minutes",
            "password_min_length", "max_upload_mb", "blocked_file_types", "ended_banner_days", "maintenance", "maintenance_message");

    @Autowired MockMvc mvc;
    @Autowired GenericDocumentService documents;
    @Autowired WorkspaceSettings settings;
    @Autowired BaobabSecurityService security;

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
        save(Map.of());
    }

    @Test
    void aLooserLimitThanTheServerIsRefusedWithTheServersLimit() {
        assertThatThrownBy(() -> save(Map.of("password_min_length", "4")))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining(String.valueOf(settings.limits().passwordMinLength()));
        assertThatThrownBy(() -> save(Map.of("max_upload_mb", "100000"))).isInstanceOf(BaobabValidationException.class);

        save(Map.of("password_min_length", "16", "time_zone", "Africa/Harare", "date_format", "15/01/2026", "currency", "USD", "currency_precision", "0"));
        var current = TenantContext.callAs(MANAGER, Baobab::settings);
        assertThat(current.security().passwordMinLength()).isEqualTo(16);
        assertThat(current.regional().timeZone()).isEqualTo(ZoneId.of("Africa/Harare"));
        assertThat(current.regional().datePattern()).isEqualTo("dd/MM/yyyy");
        assertThat(current.regional().currencyPrecision()).isZero();
        assertThat(current.today()).isEqualTo(LocalDate.now(ZoneId.of("Africa/Harare")));
    }

    @Test
    void maintenancePausesChangesButNotReadsOrSystemManagers() {
        save(Map.of("maintenance", "1", "maintenance_message", "Month end, back at 6"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest("POST", "/api/core/documents/Role")));

        // Asking is never an error: the answer is no, and the request remembers why.
        TenantContext.runAs(CLERK, () -> assertThat(security.hasDocumentPermission("Role", "CREATE")).isFalse());
        assertThat(RequestContextHolder.currentRequestAttributes().getAttribute(BaobabMaintenanceException.REQUEST_ATTRIBUTE, 0))
                .isEqualTo("Month end, back at 6");
        TenantContext.runAs(CLERK, () -> security.hasDocumentPermission("Role", "READ"));
        TenantContext.runAs(MANAGER, () -> assertThat(security.hasDocumentPermission("Role", "CREATE")).isTrue());
    }

    @Test
    void inMaintenanceAPersonStillReadsHomeBlocksAndAChangeSaysWhy() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Reader " + suffix + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content(
                "{\"role\": \"" + role + "\", \"has_access\": true, \"document_type\": \"Announcement\", \"has_read\": true, \"has_create\": true}"), ADMIN)
                .andExpect(status().isCreated());
        String person = "reader-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + person + "\", \"first_name\": \"Reader\", \"primary_role\": \"" + role + "\"}"), ADMIN)
                .andExpect(status().isCreated());
        save(Map.of("maintenance", "1", "maintenance_message", "Month end, back at 6"));

        // Home blocks load in one POST; it only reads, so it still answers.
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content(
                "{\"blocks\": [{\"fieldname\": \"recent\", \"type\": \"List\", \"settings\": {\"document\": \"Announcement\", \"limit\": \"5\"}}]}"), person)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recent.error").doesNotExist());
        // A real change is refused with the maintenance message, not as a missing permission.
        as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content(
                "{\"subject\": \"Paused\", \"show_until\": \"2099-01-01T00:00:00Z\", \"recipients\": [\"everyone\"]}"), person)
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.detail").value("Month end, back at 6"));
    }

    private ResultActions as(
            MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, actor));
    }

    @Test
    void endedBannersAreKeptAsLongAsHousekeepingSays() {
        save(Map.of("ended_banner_days", "7"));
        assertThat(TenantContext.callAs(MANAGER, Baobab::settings).housekeeping().endedBannerDays()).isEqualTo(7);
        save(Map.of());
        assertThat(TenantContext.callAs(MANAGER, Baobab::settings).housekeeping().endedBannerDays()).isEqualTo(14);
    }

    @Test
    void uploadsFollowTheFileRules() {
        save(Map.of("max_upload_mb", "1", "blocked_file_types", "[\"exe\",\"html\"]"));
        var files = TenantContext.callAs(MANAGER, Baobab::settings).files();
        assertThat(files.maxUploadBytes()).isEqualTo(1024L * 1024);
        assertThat(files.blocked("Report.HTML")).isTrue();
        assertThat(files.blocked("notes.txt")).isFalse();
    }

    @Test
    void deskGetsOnlyWhatItsScreensNeed() throws Exception {
        save(Map.of("time_zone", "Africa/Harare", "ended_banner_days", "7"));
        mvc.perform(get("/api/system/settings").header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regional.time_zone").value("Africa/Harare"))
                .andExpect(jsonPath("$.notice.announcement").doesNotExist())
                .andExpect(jsonPath("$.notice.maintenance").value(false))
                .andExpect(jsonPath("$.security").doesNotExist())
                .andExpect(jsonPath("$.housekeeping").doesNotExist());
    }

    /** Sets the named fields and empties the rest of the ones these tests use. */
    private void save(Map<String, String> values) {
        TenantContext.runAs(MANAGER, () -> {
            // Read from the database, not a cache: another test's server may have created the record since.
            BaobabDocument record = documents.getList(BaobabConstants.Resources.SYSTEM_SETTINGS, List.of(), 1, 0).stream().findFirst()
                    .orElseGet(() -> documents.getSingle(BaobabConstants.Resources.SYSTEM_SETTINGS));
            FIELDS.forEach(field -> record.getData().put(field, values.getOrDefault(field, null)));
            documents.save(record);
        });
    }
}
