package com.baobab.server.auth;

import com.baobab.core.document.User;
import com.baobab.core.exception.*;
import com.baobab.core.job.*;
import com.baobab.core.security.*;
import com.baobab.core.service.DocumentService;
import com.baobab.server.api.AuthorizedDocumentWriter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.function.Supplier;
import static com.baobab.core.security.BaobabUserFields.*;
import static com.baobab.core.utils.BaobabConstants.*;

/** User-facing lifecycle boundary. Bulk directory work uses the shared Background Job runner. */
@Service("identityJobs")
public class IdentityLifecycleService implements BaobabIdentityManager {
    private static final String BEAN="identityJobs", SOURCE="source", TARGET="target", ACTOR="actor", SYSTEM="systemSubmission";
    private final BaobabAuthenticationGateway gateway;
    private final BaobabIdentityUsers identities;
    private final JobManager jobs;
    private final AuthorizedDocumentWriter writer;
    private final BaobabSecurityService security;
    private final BaobabFieldPolicies policies;
    private final DocumentService<com.baobab.core.document.BaobabDocument> documents;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    public IdentityLifecycleService(BaobabAuthenticationGateway gateway,BaobabIdentityUsers identities,JobManager jobs,
            AuthorizedDocumentWriter writer,BaobabSecurityService security,BaobabFieldPolicies policies,
            DocumentService<com.baobab.core.document.BaobabDocument> documents,PlatformTransactionManager manager,JdbcTemplate jdbc) {
        this.gateway=gateway; this.identities=identities; this.jobs=jobs; this.writer=writer; this.security=security;
        this.policies=policies; this.documents=documents; this.tx=new TransactionTemplate(manager); this.jdbc=jdbc;
    }
    @Override public BaobabAuthenticationProvider provider() { return gateway.current(); }
    @Override public User register(BaobabRegistrationRequest request) {
        if (!TenantContext.requireTenantId().equals(request.tenantId())) throw new BaobabPermissionDeniedException("Registration tenant does not match the current context");
        var provider = gateway.current();
        var profile = provider.register(request);
        return identities.upsert(provider.source(), profile);
    }
    public String sync() { return sync(JobOptions.builder().label("Synchronize users").workload(JobWorkload.LONG).timeout(java.time.Duration.ofMinutes(30)).build()); }
    public String sync(JobOptions options) {
        requireSync(); require(BaobabAuthenticationProvider.Capability.SYNC);
        return tx.execute(status->{
            String tenant=TenantContext.requireTenantId(),source=gateway.current().source();
            jdbc.update("INSERT INTO baobab_identity_sync(tenant_id,source) SELECT ?,? WHERE NOT EXISTS (SELECT 1 FROM baobab_identity_sync WHERE tenant_id=? AND source=?)",tenant,source,tenant,source);
            var active=jdbc.queryForObject("SELECT job_name FROM baobab_identity_sync WHERE tenant_id=? AND source=? FOR UPDATE",String.class,tenant,source);
            if(active!=null && jobs.find(active).filter(job->!Set.of(JOB_STATUS_COMPLETED,JOB_STATUS_FAILED).contains(job.getStatus())).isPresent())
                throw new BaobabConflictException("A user sync is already queued or running for this source");
            String name=jobs.enqueue(BEAN,"synchronize",Map.of(SOURCE,source,ACTOR,TenantContext.requireCurrent().userId(),SYSTEM,TenantContext.requireCurrent().systemMode()),options);
            jdbc.update("UPDATE baobab_identity_sync SET job_name=? WHERE tenant_id=? AND source=?",name,tenant,source);
            return name;
        });
    }
    public String refetch(String name) { return refetch(name,JobOptions.builder().label("Refresh user").referenceType("User").referenceName(name).timeout(java.time.Duration.ofMinutes(2)).build()); }
    public String refetch(String name,JobOptions options) {
        requireSync(); require(BaobabAuthenticationProvider.Capability.REFETCH);
        var user=writer.find("User",name).orElseThrow(()->new BaobabNotFoundException("User",name));
        String source=Objects.toString(user.getData().get(IDENTITY_SOURCE),"");
        String external=Objects.toString(user.getData().get(EXTERNAL_ID),"");
        if(!source.equals(gateway.current().source()) || external.isBlank()) throw new BaobabValidationException("This user is not linked to the active identity provider");
        return jobs.enqueue(BEAN,"refresh",Map.of(SOURCE,source,TARGET,external,ACTOR,TenantContext.requireCurrent().userId(),SYSTEM,TenantContext.requireCurrent().systemMode()),options);
    }
    @BaobabJob(queue="long",label="Synchronize users",timeoutMillis=1800000)
    public JobResult synchronize(JobContext context) {
        return asSubmitter(context,()->{
            requireSync(); requireSource(context); require(BaobabAuthenticationProvider.Capability.SYNC);
            int[] count={0};
            gateway.current().sync(new BaobabUserQuery(context.tenant(),null,100,null),batch->{
                if(batch.size()>500) throw new BaobabValidationException("Directory batch exceeds 500 users");
                for(var profile:batch) { context.checkActive(); apply(profile); count[0]++; }
            });
            return JobResult.json(Map.of("processed",count[0],SOURCE,gateway.current().source()));
        });
    }
    @BaobabJob(label="Refresh user",timeoutMillis=120000)
    public JobResult refresh(JobContext context) {
        return asSubmitter(context,()->{
            requireSync(); requireSource(context); require(BaobabAuthenticationProvider.Capability.REFETCH); context.checkActive();
            var profile=gateway.current().refetch(context.tenant(),String.valueOf(context.arguments().get(TARGET)));
            context.checkActive(); var user=apply(profile); return JobResult.document("User",user.getName());
        });
    }
    private User apply(BaobabUserProfile profile) {
        return tx.execute(status->{
            var existing=identities.find(gateway.current().source(),profile.externalId());
            writer.require("User",existing.isPresent()?"WRITE":"CREATE");
            if(existing.isPresent() && writer.find("User",existing.get().getName()).isEmpty()) throw new BaobabPermissionDeniedException("Directory user is outside your record scope");
            if(!Collections.disjoint(policies.protectedFields("User"),Set.of("email","first_name","last_name","phone","enabled","status")))
                throw new BaobabPermissionDeniedException("User field policy prevents directory updates");
            var user=identities.upsert(gateway.current().source(),profile);
            if(!BaobabRecordScopes.matches(writer.conditions("User"),documents.toDocumentMap("User",user)))
                throw new BaobabPermissionDeniedException("Directory user would be outside your record scope");
            return user;
        });
    }
    private void requireSource(JobContext context) {
        if(!gateway.current().source().equals(context.arguments().get(SOURCE))) throw new BaobabConflictException("Identity provider changed since this job was queued");
    }
    private void requireSync() {
        writer.require("User","READ"); writer.require("User","WRITE");
        if(!security.hasDocumentPermission("User",SYNC_USERS)) throw new BaobabPermissionDeniedException("User synchronization is not permitted");
    }
    private void require(BaobabAuthenticationProvider.Capability capability) {
        if(!gateway.current().capabilities().contains(capability)) throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.UNSUPPORTED_OPERATION,"The identity provider does not support this operation");
    }
    private <T>T asSubmitter(JobContext context,Supplier<T> action) {
        if (Boolean.TRUE.equals(context.arguments().get(SYSTEM))) return TenantContext.callAs(TenantContext.system(context.tenant()), action);
        String actor=Objects.toString(context.arguments().get(ACTOR),"");
        var previous=BaobabSecurityContextHolder.current().orElse(null);
        try {
            var snapshot=security.resolveFreshSnapshot(context.tenant(),actor);
            if(!BaobabSecurityService.isActiveUser(snapshot)) throw new BaobabPermissionDeniedException("Submitting user is no longer active");
            BaobabSecurityContextHolder.set(snapshot);
            return TenantContext.callAs(new TenantExecution(context.tenant(),snapshot.currentUser().actor(),Set.copyOf(snapshot.roles()),false),action);
        } finally { if(previous==null) BaobabSecurityContextHolder.clear(); else BaobabSecurityContextHolder.set(previous); }
    }
}
