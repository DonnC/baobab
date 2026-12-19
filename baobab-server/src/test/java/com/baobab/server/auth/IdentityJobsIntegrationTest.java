package com.baobab.server.auth;

import com.baobab.server.BaobabServerApplication;
import com.baobab.core.job.*;
import com.baobab.core.security.*;
import com.baobab.core.service.UserService;
import com.baobab.core.exception.BaobabConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import java.util.*;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.*;
import static com.baobab.core.utils.BaobabConstants.*;

@SpringBootTest(classes=BaobabServerApplication.class,properties={"baobab.scheduling.enabled=false","baobab.jobs.initial-delay=3600000"})
@ActiveProfiles("test") @Import(IdentityJobsIntegrationTest.Config.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class IdentityJobsIntegrationTest {
    @Autowired IdentityLifecycleService lifecycle;
    @Autowired JobManager jobs;
    @Autowired JobWorker worker;
    @Autowired UserService users;
    @Autowired Probe provider;
    @Autowired BaobabIdentityUsers identities;
    @Autowired BaobabSecurityService security;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @TestConfiguration static class Config { @Bean Probe provider() { return new Probe(); } }
    static class Probe implements BaobabAuthenticationProvider {
        String external=UUID.randomUUID().toString();
        String email="sync-"+UUID.randomUUID()+"@example.org";
        @Override public String source() { return "test-directory"; }
        @Override public Set<Capability> capabilities() { return Set.of(Capability.SYNC,Capability.REFETCH); }
        @Override public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest request) { return null; }
        @Override public void sync(BaobabUserQuery query,Consumer<List<BaobabUserProfile>> batches) {
            batches.accept(List.of(new BaobabUserProfile(external,email,"Directory")));
        }
        @Override public BaobabUserProfile refetch(String tenant,String id) { return new BaobabUserProfile(id,email,"Refreshed"); }
    }
    @Test void sharedRunnerExecutesSyncAndRefetchWithIdempotentIdentityAndStoredResults() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String first=lifecycle.sync();
            assertThatThrownBy(()->lifecycle.sync()).isInstanceOf(BaobabConflictException.class);
            assertThat(jobs.find(first).orElseThrow().getStatus()).isEqualTo(JOB_STATUS_QUEUED);
            assertThat(worker.runNext()).isTrue();
            assertThat(jobs.find(first).orElseThrow().getStatus()).isEqualTo(JOB_STATUS_COMPLETED);
            assertThat(jobs.result(first).orElseThrow().value()).isEqualTo(Map.of("processed",1,"source",provider.source()));
            var user=users.getDocument("User",provider.email).orElseThrow();
            UUID id=user.getId();
            String second=lifecycle.sync(); worker.runNext();
            assertThat(jobs.find(second).orElseThrow().getStatus()).isEqualTo(JOB_STATUS_COMPLETED);
            assertThat(users.getDocument("User",provider.email).orElseThrow().getId()).isEqualTo(id);
            String refresh=lifecycle.refetch(provider.email); worker.runNext();
            assertThat(jobs.find(refresh).orElseThrow().getStatus()).isEqualTo(JOB_STATUS_COMPLETED);
            assertThat(jobs.result(refresh).orElseThrow().kind()).isEqualTo(JobResult.Kind.DOCUMENT);
            assertThat(users.getDocument("User",provider.email).orElseThrow().getFirstName()).isEqualTo("Refreshed");
        });
    }
    @Test void revokedSubmitterCannotUseQueuedWorkToWriteAsSystem() {
        String name=TenantContext.callAs(new TenantExecution("default","developer@baobab.local",Set.of(),false),lifecycle::sync);
        TenantContext.runAs(TenantContext.system("default"),()->{
            var user=users.getDocument("User","developer@baobab.local").orElseThrow();
            user.setEnabled(false);users.save(user);
            try { worker.runNext(); assertThat(jobs.find(name).orElseThrow().getStatus()).isEqualTo(JOB_STATUS_FAILED); }
            finally { user.setEnabled(true);user.setStatus("Active");users.save(user); }
        });
    }
    @Test void linkedDirectorySessionsUseCurrentLocalRolesAndStatus() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String email="linked-"+UUID.randomUUID()+"@example.org";
            var user=identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),email,"Linked"));
            var identity=new BaobabAuthenticatedUser(user.getId().toString(),email,email,"Linked","default",Set.of(),
                    Map.of("source","directory",BaobabUserFields.LOCAL_AUTHORIZATION_USER_ID,user.getId().toString()));
            assertThat(security.resolveAuthenticatedUserSnapshot(identity).roles()).isEmpty();
            UUID role=UUID.fromString(jdbc.queryForObject("SELECT id FROM tabRole WHERE tenant_id='default' AND role_name='Developer'",String.class));
            user.setPrimaryRole(role);users.save(user);
            assertThat(security.resolveAuthenticatedUserSnapshot(identity).roles()).contains("Developer");
            user.setEnabled(false);users.save(user);
            assertThat(BaobabSecurityService.isActiveUser(security.resolveAuthenticatedUserSnapshot(identity))).isFalse();
            var wrongBinding=new BaobabAuthenticatedUser(identity.id(),email,email,"Linked","default",Set.of("Developer"),
                    Map.of(BaobabUserFields.LOCAL_AUTHORIZATION_USER_ID,UUID.randomUUID().toString()));
            assertThat(BaobabSecurityService.isActiveUser(security.resolveAuthenticatedUserSnapshot(wrongBinding))).isFalse();
        });
    }

}
