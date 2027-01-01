package com.baobab.server.api;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.JobManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.*;
import com.baobab.core.service.*;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.imports.ImportPostgresIntegrationTest;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=BaobabServerApplication.class,properties="baobab.scheduling.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class CoreRecordAccessIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        if (System.getenv("BAOBAB_IMPORT_TEST_URL") != null)
            ImportPostgresIntegrationTest.database(properties);
    }
    @Autowired MockMvc mvc;
    @Autowired JobManager jobs;
    @Autowired BaobabExceptionLogger logger;
    @Autowired ExceptionLogService exceptions;
    @Autowired BResourceRegistry registry;

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant","default").header("X-Baobab-Actor",BaobabSecurityService.ADMIN_EMAIL));
    }
    @Test void genericWritesAreDeniedWhileTrustedJobAndExceptionServicesStillWork() throws Exception {
        String job=TenantContext.callAs(TenantContext.system("default"),()->jobs.enqueue("backgroundJobCleanup","purgeFinishedJobs"));
        as(get("/api/document/BackgroundJob/{name}",job)).andExpect(status().isOk());
        for (String type:BaobabConstants.Resources.SERVER_MANAGED) {
            if (registry.find(type).isEmpty()) continue;
            as(post("/api/document/{type}",type).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
            as(put("/api/document/{type}/{name}",type,job).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
            as(delete("/api/document/{type}/{name}",type,job)).andExpect(status().isForbidden());
            as(post("/api/document/{type}/{name}/method/change",type,job)).andExpect(status().isForbidden());
        }
        as(get("/api/core/document/BackgroundJob/schema")).andExpect(status().isOk()).andExpect(jsonPath("$.read_only").value(true));
        as(get("/api/core/document/Role/schema")).andExpect(status().isOk()).andExpect(jsonPath("$.read_only").value(false));
    }
    @Test void repeatReadsAreFreshAndKeepOriginalCapture() throws Exception {
        var failure=new BaobabValidationException("Repeat fixture");
        String title="repeat-"+UUID.randomUUID();
        var first=TenantContext.callAs(TenantContext.system("default"),()->logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                .source("test").throwable(failure).snapshot(Map.of("captured","original","password","must-be-masked","nested",List.of(Map.of("token","nested-sensitive-value")))).build()));
        as(get("/api/document/ExceptionLog/{name}",first.getName())).andExpect(status().isOk()).andExpect(jsonPath("$.occurrences").value(1));
        TenantContext.runAs(TenantContext.system("default"),()->logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                .source("test").throwable(failure).snapshot(Map.of("captured","later")).build()));
        as(get("/api/document/ExceptionLog/{name}",first.getName())).andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences").value(2)).andExpect(jsonPath("$.snapshot").value(Matchers.containsString("original")))
                .andExpect(jsonPath("$.snapshot").value(Matchers.not(Matchers.containsString("must-be-masked"))))
                .andExpect(jsonPath("$.snapshot").value(Matchers.not(Matchers.containsString("nested-sensitive-value"))));
    }
    @Test void summaryProjectionOmitsHeavyDataAndCannotCrossTenants() throws Exception {
        String title="summary-"+UUID.randomUUID();
        var entry=TenantContext.callAs(TenantContext.system("default"),()->logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                .source("test").message("Summary fixture").stackTrace("trace".repeat(20000)).snapshot(Map.of("payload","snapshot".repeat(10000))).build()));
        TenantContext.runAs(TenantContext.system("another-tenant"),()->logger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title).source("test").message("Other tenant").build()));
        as(get("/api/document/ExceptionLog").param("fields","name,title,occurrences,last_seen").param("title",title))
                .andExpect(status().isOk()).andExpect(header().string("X-Total-Count","1"))
                .andExpect(jsonPath("$[0].name").value(entry.getName())).andExpect(jsonPath("$[0].stack_trace").doesNotExist())
                .andExpect(jsonPath("$[0].snapshot").doesNotExist());
        for(String invalid:List.of("stack_trace","unknown","name,name","name,(SELECT password)",""))
            as(get("/api/document/ExceptionLog").param("fields",invalid)).andExpect(status().isBadRequest());
    }
}
