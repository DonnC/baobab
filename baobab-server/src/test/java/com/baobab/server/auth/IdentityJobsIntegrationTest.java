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
    @Autowired List<com.baobab.core.ai.BaobabAiTool> tools;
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
            assertThat(jobs.result(first).orElseThrow().value()).isEqualTo(Map.of("processed",1,"source",provider.source(),"disabled",0,"skipped",0));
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

    @Test void firstDirectorySignInLinksAnAdministratorsUserAndKeepsTheirRoles() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String email="added-"+UUID.randomUUID()+"@example.org";
            var added=new com.baobab.core.document.User(); added.setEmail(email); added.setName(email); added.setFirstName("Added");
            UUID role=UUID.fromString(jdbc.queryForObject("SELECT id FROM tabRole WHERE tenant_id='default' AND role_name NOT IN ('System Manager','Developer') ORDER BY role_name LIMIT 1",String.class));
            added.setPrimaryRole(role); added.setEnabled(true); added.setStatus("Active"); users.save(added);
            var linked=identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),email,"Directory"));
            assertThat(linked.getId()).isEqualTo(added.getId());
            assertThat(users.getDocument("User",email).orElseThrow().getPrimaryRole()).isEqualTo(role);
            // Now linked: another directory identity with the same email is a conflict.
            assertThatThrownBy(()->identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),email,"Other")))
                    .isInstanceOf(com.baobab.core.exception.BaobabAuthenticationException.class);
        });
    }
    @Test void theDirectoryEnablesOnlyWhatItDisabledAndLeaversAreDisabledNotDeleted() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String source="leavers-"+UUID.randomUUID().toString().substring(0,8);
            String stays=UUID.randomUUID().toString(), leaves=UUID.randomUUID().toString();
            String staysEmail="stays-"+stays+"@example.org", leavesEmail="leaves-"+leaves+"@example.org";
            identities.upsert(source,new BaobabUserProfile(stays,staysEmail,"Stays"));
            identities.upsert(source,new BaobabUserProfile(leaves,leavesEmail,"Leaves"));
            // Disabled in the directory, then enabled again: Baobab follows.
            identities.upsert(source,new BaobabUserProfile(stays,staysEmail,"Stays",null,null,false,Map.of()));
            assertThat(users.getDocument("User",staysEmail).orElseThrow().getStatus()).isEqualTo("Disabled");
            identities.upsert(source,new BaobabUserProfile(stays,staysEmail,"Stays",null,null,true,Map.of()));
            assertThat(users.getDocument("User",staysEmail).orElseThrow().getStatus()).isEqualTo("Active");
            // An administrator's disabling is not undone by the directory.
            var user=users.getDocument("User",staysEmail).orElseThrow(); user.setEnabled(false); user.setStatus("Disabled"); users.save(user);
            identities.upsert(source,new BaobabUserProfile(stays,staysEmail,"Stays",null,null,true,Map.of()));
            assertThat(users.getDocument("User",staysEmail).orElseThrow().getStatus()).isEqualTo("Disabled");
            // A full sync that no longer lists someone disables them; the record stays.
            assertThat(identities.disableMissing(source,Set.of(stays))).isEqualTo(1);
            var gone=users.getDocument("User",leavesEmail).orElseThrow();
            assertThat(gone.getStatus()).isEqualTo("Disabled");
            assertThat(gone.getData().get(BaobabIdentityUsers.DISABLED_BY_DIRECTORY)).isEqualTo(true);
            assertThat(identities.linkedCount(source)).isEqualTo(2);
        });
    }
    @Test void theAssistantKnowsHowSignInAndSyncWorkWithoutSecrets() {
        var tool=tools.stream().filter(t->t.name().equals("read_system_facts")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        var facts=(Map<String,Object>)TenantContext.callAs(new TenantExecution("default","developer@baobab.local",Set.of(),false),
                ()->tool.execute(Map.of(),new com.baobab.core.ai.BaobabAiToolContext("c",null,null,false)));
        assertThat(facts).containsKeys("sign_in","directory_sync","background_jobs","errors_last_day","published_workflows","installed_apps","roles_writing_code_others_run");
        assertThat(((Map<?,?>)facts.get("sign_in")).get("identity_source")).isEqualTo("test-directory");
        assertThat(facts.toString().toLowerCase()).doesNotContain("password").doesNotContain("bind-user");
    }
    @Test void aDeletedUsersPasswordAndLinkDoNotPassToANewAccount() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            String email="gone-"+UUID.randomUUID()+"@example.org";
            var user=identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),email,"Gone"));
            storePassword(email);
            users.delete(users.getDocument("User",email).orElseThrow());
            assertThat(hasPassword(email)).isFalse();
            assertThat(identities.isLinked(email)).isFalse();
            var again=new com.baobab.core.document.User(); again.setEmail(email); again.setName(email); again.setFirstName("New"); users.save(again);
            assertThat(hasPassword(email)).isFalse();
            assertThat(user.getId()).isNotEqualTo(again.getId());
        });
    }
    @Test void privilegedAccountsAreNeverLinkedByEmailAndLinkedPeopleLoseBaobabPasswords() {
        TenantContext.runAs(TenantContext.system("default"),()->{
            assertThatThrownBy(()->identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),"admin@baobab.local","Mallory")))
                    .isInstanceOf(com.baobab.core.exception.BaobabAuthenticationException.class);
            assertThat(identities.isLinked("admin@baobab.local")).isFalse();
            String dev="dev-"+UUID.randomUUID()+"@example.org";
            var developer=new com.baobab.core.document.User(); developer.setEmail(dev); developer.setName(dev); developer.setFirstName("Dev");
            developer.setPrimaryRole(UUID.fromString(jdbc.queryForObject("SELECT id FROM tabRole WHERE tenant_id='default' AND role_name='Developer'",String.class))); users.save(developer);
            assertThatThrownBy(()->identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),dev,"Dev")))
                    .isInstanceOf(com.baobab.core.exception.BaobabAuthenticationException.class);
            String email="plain-"+UUID.randomUUID()+"@example.org";
            var added=new com.baobab.core.document.User(); added.setEmail(email); added.setName(email); added.setFirstName("Plain"); users.save(added);
            storePassword(email);
            identities.upsert("directory",new BaobabUserProfile(UUID.randomUUID().toString(),email,"Plain"));
            assertThat(hasPassword(email)).isFalse();
        });
    }
    private void storePassword(String email) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_auth_credentials (tenant_id VARCHAR(100) NOT NULL, user_name VARCHAR(254) NOT NULL, password_hash VARCHAR(100) NOT NULL, must_change BOOLEAN DEFAULT FALSE NOT NULL, PRIMARY KEY (tenant_id, user_name))");
        jdbc.update("INSERT INTO baobab_auth_credentials(tenant_id,user_name,password_hash,must_change) VALUES ('default',?,'{noop}x',false)",email);
    }
    private boolean hasPassword(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials WHERE tenant_id='default' AND user_name=?",Integer.class,email)>0;
    }
}
