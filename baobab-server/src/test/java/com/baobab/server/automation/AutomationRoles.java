package com.baobab.server.automation;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.baobab.core.Baobab;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.support.StaticApplicationContext;

/** What the roles in these tests may do with automation runs, without a database of roles. */
class AutomationRoles implements BeforeEachCallback, AfterEachCallback {

    private static final Map<String, Set<String>> GRANTS = Map.of(
            "System Manager", Set.of("read", "operate"),
            "Developer", Set.of("read", "operate"),
            "Automation Operator", Set.of("read", "operate"),
            "Automation Viewer", Set.of("read"));

    private Baobab baobab;

    @Override
    public void beforeEach(ExtensionContext context) {
        var security = mock(BaobabSecurityService.class);
        when(security.hasDocumentPermission(anyString(), anyString())).thenAnswer(call ->
                "AutomationRun".equals(call.getArgument(0)) && TenantContext.requireCurrent().roles().stream()
                        .anyMatch(role -> GRANTS.getOrDefault(role, Set.of()).contains(call.<String>getArgument(1))));
        var beans = new StaticApplicationContext();
        beans.getBeanFactory().registerSingleton("security", security);
        baobab = new Baobab();
        baobab.setApplicationContext(beans);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        baobab.destroy();
    }
}
