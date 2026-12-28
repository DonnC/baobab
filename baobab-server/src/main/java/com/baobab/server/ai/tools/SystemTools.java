package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.document.BackgroundJob;
import com.baobab.core.document.InstalledApp;
import com.baobab.core.document.ScheduledJob;
import com.baobab.core.document.Workflow;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabUserFields;
import com.baobab.core.security.TenantContext;
import com.baobab.server.auth.AdSettings;
import com.baobab.server.auth.BaobabAuthenticationGateway;
import com.baobab.server.auth.BaobabIdentityUsers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How this Baobab is set up and how it is doing, for anyone who asks the assistant: sign-in method, directory sync,
 * jobs, errors, workflows and apps. Read as the system, so the answer is the same for everyone; it holds counts and
 * settings only, never record data, and never secrets (passwords, keys, lookup accounts). People who manage sign-in
 * also get the directory address.
 */
@Configuration
public class SystemTools {
    private static final String SYNC_JOB = "identityJobs.synchronizeAll";

    @Bean
    BaobabAiTool systemFactsTool(BaobabDB db, BaobabAuthenticationGateway gateway, ObjectProvider<AdSettings> settings,
                                 BaobabSecurityService security, BaobabIdentityUsers identities, com.baobab.core.metadata.BResourceRegistry registry) {
        return new BaobabAiTool() {
            public String name() { return "read_system_facts"; }
            public String description() {
                return "How this Baobab is set up and doing now: how people sign in (Baobab passwords, a directory such "
                        + "as Active Directory, or another provider), whether users sync from the directory, when the "
                        + "next and last sync ran and what they did, failed and waiting background jobs, errors in the "
                        + "last day, published workflows and installed apps. Use it for any question about the system "
                        + "itself rather than its records. Holds no secrets and no record data.";
            }
            public Map<String, Object> inputSchema() { return AiSchemas.object(List.of()); }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String tenant = TenantContext.requireTenantId();
                boolean managesSignIn = security.hasDocumentPermission("User", BaobabUserFields.MANAGE_AUTHENTICATION);
                return TenantContext.callAs(TenantContext.system(tenant), () -> facts(db, registry, identities, gateway, settings.getIfAvailable(), managesSignIn));
            }
        };
    }

    static Map<String, Object> facts(BaobabDB db, com.baobab.core.metadata.BResourceRegistry registry, BaobabIdentityUsers identities, BaobabAuthenticationGateway gateway, AdSettings settings, boolean managesSignIn) {
        var facts = new LinkedHashMap<String, Object>();
        var provider = gateway.current();
        boolean directory = provider.capabilities().contains(BaobabAuthenticationProvider.Capability.SYNC);
        var signIn = new LinkedHashMap<String, Object>();
        signIn.put("method", provider.getClass().getSimpleName().contains("NativeAd") ? "Active Directory (LDAPS)"
                : directory ? "Directory provider '" + provider.source() + "'" : "Baobab passwords, or the configured provider '" + provider.source() + "'");
        signIn.put("identity_source", provider.source());
        signIn.put("first_sign_in", directory ? "Adds the person, or links a user an administrator added with the same email" : "Only users added in Baobab can sign in");
        if (settings != null) {
            signIn.put("directory_settings_in_desk", settings.manageable());
            if (managesSignIn && directory) signIn.put("directory_address", settings.running("url"));
        }
        facts.put("sign_in", signIn);
        if (directory) {
            var sync = new LinkedHashMap<String, Object>();
            db.getList(ScheduledJob.class, List.of(new FilterCriterion("job_name", SqlFilterOperator.EQ, SYNC_JOB)), 1, 0).stream().findFirst().ifPresent(job -> {
                sync.put("schedule", "1st and 15th of each month, 01:00 (" + job.getSchedule() + ")");
                sync.put("enabled", job.getEnabled());
                sync.put("next_run", job.getNextRunAt());
                sync.put("last_run", job.getLastRunAt());
                sync.put("last_status", job.getLastStatus());
            });
            db.getList(BackgroundJob.class, List.of(new FilterCriterion("method_name", SqlFilterOperator.EQ, "synchronize")),
                    ListOrder.descending("created_at"), 1, 0).stream().findFirst().ifPresent(job -> {
                sync.put("latest_sync", Map.of("status", String.valueOf(job.getStatus()), "started", String.valueOf(job.getCreatedAt()),
                        "result", java.util.Objects.toString(job.getData().get("result_json"), "")));
            });
            sync.put("linked_users", identities.linkedCount(provider.source()));
            sync.put("leavers", "People the directory no longer lists are disabled at the next sync, never deleted; a sync that finds under half of the linked people disables nobody");
            sync.put("locked_accounts", "A directory lockout is shown at sign-in and never copied to Baobab; it clears in the directory");
            facts.put("directory_sync", sync);
        }
        Instant dayAgo = Instant.now().minus(Duration.ofDays(1));
        facts.put("background_jobs", Map.of(
                "failed_last_day", count(db, registry, "BackgroundJob", List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "FAILED"), new FilterCriterion("created_at", SqlFilterOperator.GTE, dayAgo))),
                "queued", count(db, registry, "BackgroundJob", List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "QUEUED"))),
                "running", count(db, registry, "BackgroundJob", List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "RUNNING")))));
        facts.put("roles_writing_code_others_run", codeAuthorRoles(db));
        facts.put("errors_last_day", count(db, registry, "ExceptionLog", List.of(new FilterCriterion("modified_at", SqlFilterOperator.GTE, dayAgo))));
        // Lists for the assistant to name, the first of each; the counts say how many there are in all.
        facts.put("published_workflows_count", count(db, registry, "Workflow", List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Published"))));
        facts.put("installed_apps_count", count(db, registry, "InstalledApp", List.of(new FilterCriterion("installed", SqlFilterOperator.EQ, true))));
        facts.put("published_workflows", db.getList(Workflow.class, List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Published")), 50, 0)
                .stream().map(w -> w.getWorkflowName() + " (" + w.getDocumentType() + ")").distinct().toList());
        facts.put("installed_apps", db.getList(InstalledApp.class, List.of(new FilterCriterion("installed", SqlFilterOperator.EQ, true)), 100, 0)
                .stream().map(a -> a.getAppLabel() + " " + a.getAppVersion() + (Boolean.FALSE.equals(a.getEnabled()) ? " (disabled)" : "")).toList());
        return facts;
    }

    private static long count(BaobabDB db, com.baobab.core.metadata.BResourceRegistry registry, String type, List<FilterCriterion> filters) {
        return registry.find(type).map(definition -> db.count(definition, filters)).orElse(0L);
    }

    /** Code-carrying documents: whoever can create or change them runs code, or sends HTML, as the people who open them. */
    static final List<String> CODE_TYPES = List.of(com.baobab.core.utils.BaobabConstants.Resources.CLIENT_SCRIPT,
            com.baobab.core.utils.BaobabConstants.Resources.WEB_PAGE, com.baobab.core.utils.BaobabConstants.Resources.NOTIFICATION_TEMPLATE,
            com.baobab.core.utils.BaobabConstants.Resources.EMAIL_LAYOUT);

    /** Roles other than System Manager and Developer that may write form scripts, web pages or templates: each is a role to trust fully. */
    static List<String> codeAuthorRoles(BaobabDB db) {
        var grants = com.baobab.core.persistence.BaobabPages.all((filters, order, size) -> db.getList(com.baobab.core.document.RolePermission.class, filters, order, size, 0),
                List.of(new FilterCriterion("document_type", SqlFilterOperator.IN, CODE_TYPES)));
        var writing = grants.stream().filter(grant -> grant.getRole() != null && (Boolean.TRUE.equals(grant.getHasWrite())
                || Boolean.TRUE.equals(grant.getHasCreate()) || Boolean.TRUE.equals(grant.getCanDesign()))).toList();
        var roles = new java.util.TreeSet<String>();
        if (writing.isEmpty()) return List.of();
        var names = new java.util.HashMap<java.util.UUID, String>();
        com.baobab.core.persistence.BaobabPages.all((filters, order, size) -> db.getList(com.baobab.core.document.Role.class, filters, order, size, 0),
                List.of(new FilterCriterion("id", SqlFilterOperator.IN, writing.stream().map(grant -> grant.getRole().toString()).distinct().toList())))
                .forEach(role -> names.put(role.getId(), role.getRoleName()));
        for (var grant : writing) {
            String name = names.get(grant.getRole());
            if (name == null || com.baobab.core.security.BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(name)
                    || com.baobab.core.security.BaobabSecurityService.ROLE_DEVELOPER.equals(name)) continue;
            roles.add(name + " (" + grant.getDocumentType() + ")");
        }
        return List.copyOf(roles);
    }
}
