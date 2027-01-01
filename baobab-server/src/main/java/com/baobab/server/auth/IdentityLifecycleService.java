package com.baobab.server.auth;

import com.baobab.core.document.User;
import com.baobab.core.exception.*;
import com.baobab.core.job.*;
import com.baobab.core.security.*;
import com.baobab.server.api.AuthorizedDocumentWriter;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    public IdentityLifecycleService(BaobabAuthenticationGateway gateway,BaobabIdentityUsers identities,JobManager jobs,
            AuthorizedDocumentWriter writer,BaobabSecurityService security,BaobabFieldPolicies policies,
            PlatformTransactionManager manager,JdbcTemplate jdbc) {
        this.gateway=gateway; this.identities=identities; this.jobs=jobs; this.writer=writer; this.security=security;
        this.policies=policies; this.tx=new TransactionTemplate(manager); this.jdbc=jdbc;
    }
    @Override public BaobabAuthenticationProvider provider() { return gateway.current(); }
    @Override public User register(BaobabRegistrationRequest request) {
        if (!TenantContext.requireTenantId().equals(request.tenantId())) throw new BaobabPermissionDeniedException("Registration tenant does not match the current context");
        var provider = gateway.current();
        var profile = provider.register(request);
        return identities.upsert(provider.source(), profile);
    }
    public String sync() { return sync(JobOptions.builder().label("Synchronize users").workload(JobWorkload.LONG).timeout(Duration.ofMinutes(30)).build()); }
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
    /** The latest sync for the active source and the next scheduled one, for the settings screen. */
    public Map<String,Object> syncStatus() {
        writer.require("User","READ");
        var result=new LinkedHashMap<String,Object>();
        var provider=gateway.current();
        result.put("supported",provider.capabilities().contains(BaobabAuthenticationProvider.Capability.SYNC));
        String tenant=TenantContext.requireTenantId();
        var names=jdbc.queryForList("SELECT job_name FROM baobab_identity_sync WHERE tenant_id=? AND source=?",String.class,tenant,provider.source());
        String name=names.isEmpty()?null:names.getFirst();
        if(name!=null) TenantContext.callAs(TenantContext.system(tenant),()->jobs.find(name)).ifPresent(job->{
            var last=new LinkedHashMap<String,Object>();
            last.put("status",job.getStatus()); last.put("started",String.valueOf(job.getCreatedAt())); last.put("changed",String.valueOf(job.getModifiedAt()));
            TenantContext.callAs(TenantContext.system(tenant),()->jobs.result(name)).ifPresent(done->last.put("result",done.value()));
            Object error=job.getData().get("error_log");
            if(JOB_STATUS_FAILED.equals(job.getStatus()) && error!=null) last.put("error",Objects.toString(error).lines().findFirst().orElse(""));
            result.put("last",last);
        });
        var next=jdbc.queryForList("SELECT next_run_at,enabled FROM tabScheduledJob WHERE job_name='identityJobs.synchronizeAll' LIMIT 1");
        if(!next.isEmpty()) { result.put("nextRun",String.valueOf(next.getFirst().get("next_run_at"))); result.put("scheduled",next.getFirst().get("enabled")); }
        return result;
    }

    public String refetch(String name) { return refetch(name,JobOptions.builder().label("Refresh user").referenceType("User").referenceName(name).timeout(Duration.ofMinutes(2)).build()); }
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
            int[] count={0},skipped={0}; var seen=new HashSet<String>();
            String source=gateway.current().source();
            gateway.current().sync(new BaobabUserQuery(context.tenant(),null,100,null),batch->{
                if(batch.size()>500) throw new BaobabValidationException("Directory batch exceeds 500 users");
                for(var profile:batch) {
                    context.checkActive(); seen.add(profile.externalId());
                    // One person whose email belongs to another or a protected account does not stop everyone else.
                    try { apply(profile); count[0]++; }
                    catch(BaobabAuthenticationException conflict) {
                        if(conflict.getReason()!=BaobabAuthenticationException.Reason.IDENTITY_CONFLICT) throw conflict;
                        skipped[0]++;
                    }
                }
            });
            // Leavers: linked people the directory no longer lists are disabled, never deleted. A sync that finds far
            // fewer people than are linked (a wrong filter, a partial answer) disables nobody and says so.
            int linked=identities.linkedCount(source);
            if(linked>0 && (seen.isEmpty() || (linked>3 && seen.size()<linked/2)))
                return JobResult.json(Map.of("processed",count[0],SOURCE,source,"disabled",0,"skipped",skipped[0],
                        "note","The directory listed "+seen.size()+" of "+linked+" linked people, so nobody was disabled. Check the search filter."));
            int disabled=tx.execute(status->identities.disableMissing(source,seen));
            return JobResult.json(Map.of("processed",count[0],SOURCE,source,"disabled",disabled,"skipped",skipped[0]));
        });
    }
    /** Every other week, each workspace using a directory brings its users up to date. Skipped where nothing syncs. */
    @BaobabJob(schedule="0 0 1 1,15 * *", description="Brings users up to date from the directory on the 1st and 15th of each month: new people, changes and leavers.")
    public void synchronizeAll() {
        var provider=gateway.current();
        if(!provider.capabilities().contains(BaobabAuthenticationProvider.Capability.SYNC)) return;
        String tenant=provider instanceof NativeAdAuthenticationProvider ad?ad.tenant():"default";
        TenantContext.runAs(TenantContext.system(tenant),()->{
            try { sync(); }
            catch(BaobabConflictException running) { /* a sync is already queued or running */ }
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
            if(writer.find("User",user.getName()).isEmpty())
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
        return security.callAsUser(context.tenant(),Objects.toString(context.arguments().get(ACTOR),""),action);
    }
}
