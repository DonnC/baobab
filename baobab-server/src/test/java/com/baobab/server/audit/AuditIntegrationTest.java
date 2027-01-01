package com.baobab.server.audit;

import com.baobab.core.audit.*;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.document.*;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.imports.ImportPostgresIntegrationTest;
import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=BaobabServerApplication.class,properties="baobab.scheduling.enabled=false")
@AutoConfigureMockMvc
@Import(AuditIntegrationTest.Policies.class)
@ActiveProfiles("test")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AuditIntegrationTest {
    @TestConfiguration
    static class Policies {
        @Bean BaobabFieldPolicy historicalPolicy() {
            return new BaobabFieldPolicy() {
                @Override public void beforeResponse(String type,Map<String,Object> record) {
                    if("Role".equals(type)) record.remove("description");
                }
            };
        }
        @Bean BaobabRecordScope roleScope() {
            return type -> "Role".equals(type)?List.of(new FilterCriterion("role_name",SqlFilterOperator.NE,"Audit hidden role")):List.of();
        }
    }
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        if (System.getenv("BAOBAB_IMPORT_TEST_URL") != null)
            ImportPostgresIntegrationTest.database(properties);
    }
    @Autowired BaobabJsonUtils json;
    @Autowired AuditRecorder audit;
    @Autowired DocumentService<BaobabDocument> documents;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired BaobabListQueryPlanner planner;
    @Autowired BResourceRegistry registry;
    private String table(String type) {return planner.sqlDialect().tableName(registry.getRequired(type).tableName());}
    @Autowired MockMvc mvc;
    private <T> T as(String tenant,Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution(tenant,"audit-test-user",Set.of(),false),work);
    }
    private long count(String reference) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table("AuditEvent") + " WHERE reference_id = ?",Long.class,reference);
    }
    @Test void lifecycleEventsAndChangesRollbackTogetherAndDeletesRetainIdentity() {
        as("default",()->{
            String key="Audit role "+UUID.randomUUID();
            GenericDocument doc=new GenericDocument();doc.setResourceType("Role");doc.getData().put("role_name",key);
            BaobabDocument saved=documents.insert("Role",doc);
            String id=saved.getId().toString();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(count(id)).isEqualTo(1));
            assertThat(jdbc.queryForObject("SELECT action FROM " + table("AuditEvent") + " WHERE reference_id = ?",String.class,id)).isEqualTo(AuditFields.DOCUMENT_CREATED);
            saved.getData().put("description","Updated");
            documents.save(saved);await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(count(id)).isEqualTo(2));
            new TransactionTemplate(transactions).executeWithoutResult(status->{
                audit.recordSync("app.rolled_back","Role",id);
                status.setRollbackOnly();
            });
            assertThat(count(id)).isEqualTo(2);
            documents.delete(saved);await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(count(id)).isEqualTo(3));
            assertThat(jdbc.queryForList("SELECT action FROM " + table("AuditEvent") + " WHERE reference_id = ?",String.class,id)).contains(AuditFields.DOCUMENT_DELETED);
            return null;
        });
    }
    @Test void customEventsAreBoundedMaskedScopedAndCorrelated() throws Exception {
        String name=as("default",()->{
            var request=AuditExecutionContext.create("external-id","POST","/api/test","127.0.0.1","test-agent");
            return BaobabExecution.current().withAudit(request).call(()->{
                String id=audit.recordSync(AuditEventRequest.builder().action("custom.reviewed").details(Map.of("password","sensitive-one","nested",List.of(Map.of("token","sensitive-two")))).build());
                assertThat(documents.toDocumentMap("AuditEvent",documents.getDocument("AuditEvent",id).orElseThrow()).toString()).contains("***","external-id").doesNotContain("sensitive-one","sensitive-two");
                assertThatThrownBy(()->audit.recordSync(AuditEventRequest.builder().action("custom.big").details(Map.of("value","x".repeat(20000))).build())).isInstanceOf(BaobabValidationException.class);
                return id;
            });
        });
        as("other-tenant",()->{assertThat(documents.getDocument("AuditEvent",name)).isEmpty();return null;});
        mvc.perform(post("/api/document/AuditEvent").header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        assertThat(AuditExecutionContext.current()).isEmpty();
    }
    @Test void requestCaptureUsesResolvedActorAndServerCorrelation() throws Exception {
        var result=mvc.perform(post("/api/document/AuditEvent").contentType("application/json").content("{}").header(BaobabConstants.HEADER_TENANT,"default")
                .header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL).header(BaobabConstants.HEADER_REQUEST_ID,"spoofed-request-id"))
                .andExpect(status().isForbidden()).andReturn();
        String id=result.getResponse().getHeader(BaobabConstants.HEADER_AUDIT_ID);
        assertThat(id).isNotBlank().isNotEqualTo("spoofed-request-id");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table("AuditEvent") + " WHERE request_id = ?",Long.class,id)).isEqualTo(1));
        assertThat(jdbc.queryForObject("SELECT actor FROM " + table("AuditEvent") + " WHERE request_id = ? AND category = ?",String.class,id,AuditCategory.REQUEST.name())).isEqualTo(BaobabSecurityService.ADMIN_EMAIL);
        assertThat(jdbc.queryForObject("SELECT external_request_id FROM " + table("AuditEvent") + " WHERE request_id = ? AND category = ?",String.class,id,AuditCategory.REQUEST.name())).isEqualTo("spoofed-request-id");
        assertThat(AuditExecutionContext.current()).isEmpty();
    }
    @Test void failedLoginIsIndependentAndCannotBeAssignedToAClaimedTenantOrActor() throws Exception {
        var result=mvc.perform(post("/api/auth/login").header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL)
                .header(BaobabConstants.HEADER_TENANT,"claimed-unverified").contentType("application/json")
                .content("{\"username\":\"unknown-user\",\"password\":\"never-store-this\"}"))
                .andExpect(status().isUnauthorized()).andReturn();
        String id=result.getResponse().getHeader(BaobabConstants.HEADER_AUDIT_ID);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table("AuditEvent") + " WHERE request_id = ?",Long.class,id)).isEqualTo(1));
        var row=jdbc.queryForMap("SELECT tenant_id,actor,action,outcome,additional_data FROM " + table("AuditEvent") + " WHERE request_id = ?",id);
        assertThat(row.values().toString()).contains("__baobab_security__","anonymous","auth.login","DENIED").doesNotContain("never-store-this",BaobabSecurityService.ADMIN_EMAIL);
    }
    @Test void businessMutationAndItsAuditReallyRollbackTogether() {
        as("default",()->{
            String key="Rollback role "+UUID.randomUUID();
            final String[] id={null};
            new TransactionTemplate(transactions).executeWithoutResult(status->{
                GenericDocument doc=new GenericDocument();doc.getData().put("role_name",key);
                id[0]=documents.insert("Role",doc).getId().toString();
                assertThat(count(id[0])).isZero();status.setRollbackOnly();
            });
            assertThat(count(id[0])).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table("Role") + " WHERE role_name = ?",Long.class,key)).isZero();
            return null;
        });
    }
    @Test void recordActivityRequiresSourceScopeAndWithholdsProtectedHistoricalValues() throws Exception {
        String[] refs=as("default",()->{
            GenericDocument role=new GenericDocument();role.getData().put("role_name","Audit visible role "+UUID.randomUUID());
            var visible=documents.insert("Role",role);
            GenericDocument hidden=new GenericDocument();hidden.getData().put("role_name","Audit hidden role");
            var privateRole=documents.insert("Role",hidden);
            GenericDocument version=new GenericDocument();version.getData().put("ref_type","Role");version.getData().put("ref_id",visible.getId().toString());
            version.getData().put("changed_by","audit-test-user");version.getData().put("changes",json.writeSnapshot(Map.of("description",Map.of("old","private-history-one","new","private-history-two"))));
            var change=documents.insert("Version",version);
            await().atMost(Duration.ofSeconds(5)).untilAsserted(()->assertThat(count(visible.getId().toString())).isEqualTo(1));
            return new String[]{visible.getName(),privateRole.getName(),change.getName()};
        });
        mvc.perform(get("/api/audit/document/Role/{name}",refs[0]).header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].action").value(AuditFields.DOCUMENT_CREATED));
        var response=mvc.perform(get("/api/audit/document/Role/{name}/versions",refs[0]).header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("private-history-one","private-history-two");
        var single=mvc.perform(get("/api/audit/document/Role/{name}/versions/{version}",refs[0],refs[2])
                .header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(single).doesNotContain("private-history-one","private-history-two");
        mvc.perform(get("/api/audit/document/Role/{name}/versions/{version}",refs[1],refs[2])
                .header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL)).andExpect(status().isNotFound());

        mvc.perform(get("/api/audit/document/Role/{name}",refs[1]).header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL)).andExpect(status().isNotFound());
        mvc.perform(get("/api/audit/document/Role/{name}/versions",refs[1]).header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL)).andExpect(status().isNotFound());
    }
    @Test void trustedMaintenanceCanRemoveAnEventWithoutAFrameworkRetentionWorker() {
        as("default",()->{
            String id=audit.recordSync("custom.retention_fixture","Role","maintenance-test");
            var event=documents.getDocument("AuditEvent",id).orElseThrow();
            assertThatThrownBy(()->documents.save(event)).isInstanceOf(BaobabValidationException.class);
            documents.delete(event);assertThat(documents.getDocument("AuditEvent",id)).isEmpty();return null;
        });
    }
    @Test void explicitSynchronousAuditFailureRejectsTheBusinessMutation() {
        as("default",()->{
            UUID id=UUID.randomUUID();String roleName="Rejected audit fixture "+UUID.randomUUID();
            String constraint="audit_test_"+UUID.randomUUID().toString().replace("-","");
            jdbc.execute("ALTER TABLE "+table("AuditEvent")+" ADD CONSTRAINT "+constraint+" CHECK (reference_id <> '"+id+"')");
            try {
                GenericDocument role=new GenericDocument();role.setId(id);role.getData().put("role_name",roleName);
                assertThatThrownBy(()->new TransactionTemplate(transactions).executeWithoutResult(status->{
                    documents.insert("Role",role);audit.recordSync("custom.required_evidence","Role",id.toString());
                })).isInstanceOf(BaobabPersistenceException.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table("Role")+" WHERE role_name = ?",Long.class,roleName)).isZero();
                assertThat(count(id.toString())).isZero();
            } finally {jdbc.execute("ALTER TABLE "+table("AuditEvent")+" DROP CONSTRAINT "+constraint);}
            return null;
        });
    }
    @Test void routineSuccessfulReadsDoNotFillTheLedger() throws Exception {
        var result=mvc.perform(get("/api/document/Role").header(BaobabConstants.HEADER_ACTOR,BaobabSecurityService.ADMIN_EMAIL))
                .andExpect(status().isOk()).andReturn();
        String id=result.getResponse().getHeader(BaobabConstants.HEADER_AUDIT_ID);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table("AuditEvent")+" WHERE request_id = ?",Long.class,id)).isZero();
    }

}
