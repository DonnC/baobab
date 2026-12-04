package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import org.springframework.beans.factory.ObjectProvider;

final class AutomationAuthorization {
    static boolean operates() { return TenantContext.requireCurrent().roles().stream().anyMatch(
        java.util.Set.of("System Manager", "Developer", "Automation Operator")::contains); }
    static boolean reads() { return operates() || TenantContext.requireCurrent().roles().contains("Automation Viewer"); }
    static void reader() { if (!reads()) throw new BaobabPermissionDeniedException("Automation read permission required"); }
    static void operator() { if (!operates()) throw new BaobabPermissionDeniedException("Automation management permission required"); }
    static void worker(ObjectProvider<AutomationWorkerGrant> grants, String implementation) {
        worker(grants, null, implementation);
    }
    static void worker(ObjectProvider<AutomationWorkerGrant> grants, AutomationCatalog catalog, String implementation) {
        var current = TenantContext.requireCurrent();
        var available = catalog == null ? grants.orderedStream() : catalog.grants().stream();
        if (implementation == null || available.noneMatch(g -> g.tenant().equals(current.tenantId())
                && g.principal().equals(current.userId()) && g.implementations().contains(implementation)))
            throw new BaobabPermissionDeniedException("Worker implementation not granted");
    }
    static void assigned(AutomationEngine engine, ObjectProvider<AutomationWorkerGrant> grants, String id, String assignment) {
        assigned(engine, grants, null, id, assignment);
    }
    static void assigned(AutomationEngine engine, ObjectProvider<AutomationWorkerGrant> grants, AutomationCatalog catalog, String id, String assignment) {
        var run = engine.get(id);
        var owned = run.attempts.stream().filter(a -> a.id().equals(assignment) && a.worker().equals(TenantContext.requireCurrent().userId()))
            .findFirst().orElseThrow(() -> new BaobabPermissionDeniedException("Assignment belongs to another worker"));
        worker(grants, catalog, owned.implementation());
    }
}
