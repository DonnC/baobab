package com.baobab.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.tools.ToolProvider;
import static org.junit.jupiter.api.Assertions.*;

class InstalledAppContextInitializerTest {
    @TempDir Path root;

    @Test void dynamicallyLoadedConfigurationBeansUseTheHostEnvironmentBeforeRefresh() throws Exception {
        Path app = root.resolve("baobab-apps/baobab-fixture");
        Path classes = app.resolve("classes");
        Files.createDirectories(classes);
        Files.createDirectories(root.resolve(".baobab"));
        Files.writeString(root.resolve(".baobab/installed-apps.json"), """
            {"version":1,"apps":[{"app_id":"fixture","artifact_id":"baobab-fixture","enabled":true,"installed":true,"install_order":1}]}
            """);
        Files.writeString(app.resolve("baobab-app.json"), """
            {"app_id":"fixture","app_name":"baobab-fixture","app_label":"Fixture","artifact_id":"baobab-fixture",
             "package_name":"example.dynamicfixture","version":"0.1.0","manifest_version":"1","author":"Fixture",
             "description":"Dynamic configuration regression","dependencies":["baobab-core"]}
            """);
        Path java = root.resolve("FixtureConfiguration.java");
        Files.writeString(java, """
            package example.dynamicfixture;
            @org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
            @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="fixture.enabled",havingValue="true")
            public class FixtureConfiguration {
                @org.springframework.context.annotation.Bean("fixtureValue")
                public String value(@org.springframework.beans.factory.annotation.Value("${fixture.value}") String value) { return value; }
            }
            """);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-classpath", System.getProperty("java.class.path"), "-d", classes.toString(), java.toString()));
        String old = System.getProperty("baobab.bootstrap.workspaceRoot");
        System.setProperty("baobab.bootstrap.workspaceRoot", root.toString());
        try {
            for (boolean enabled : new boolean[] {true, false}) {
                try (var context = new AnnotationConfigApplicationContext()) {
                    context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture", Map.of(
                        "fixture.enabled", enabled, "fixture.value", "from-host")));
                    new InstalledAppContextInitializer().initialize(context);
                    context.refresh();
                    assertEquals(enabled, context.containsBean("fixtureValue"));
                    if (enabled) assertEquals("from-host", context.getBean("fixtureValue"));
                }
            }
        } finally {
            if (old == null) System.clearProperty("baobab.bootstrap.workspaceRoot");
            else System.setProperty("baobab.bootstrap.workspaceRoot", old);
        }
    }
}
