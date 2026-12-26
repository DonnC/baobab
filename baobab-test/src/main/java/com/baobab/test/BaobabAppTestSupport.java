package com.baobab.test;

import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Registers the Spring beans of every app whose {@code baobab-app.json} is on the test classpath, by its
 * {@code package_name}, the way an installed app's beans are registered at run time, and offers {@link BaobabTestClient}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class BaobabAppTestSupport {

    /** The empty workspace the baobab-test profile points at; made before the server's beans need it. */
    static final java.nio.file.Path WORKSPACE = java.nio.file.Path.of("target", "baobab-test", "workspace");

    @Bean
    static BeanDefinitionRegistryPostProcessor baobabTestAppComponents() {
        return registry -> {
            try {
                java.nio.file.Files.createDirectories(WORKSPACE.resolve("baobab-apps"));
                java.nio.file.Files.createDirectories(WORKSPACE.resolve(".baobab"));
            } catch (IOException failed) {
                throw new IllegalStateException("Cannot make the test workspace " + WORKSPACE.toAbsolutePath(), failed);
            }
            scanApps(registry);
        };
    }

    @Bean
    BaobabTestClient baobabTestClient(MockMvc mvc) {
        return new BaobabTestClient(mvc);
    }

    private static void scanApps(BeanDefinitionRegistry registry) {
        ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(registry, true);
        try {
            for (Resource manifest : new PathMatchingResourcePatternResolver().getResources("classpath*:baobab-app.json")) {
                try (InputStream in = manifest.getInputStream()) {
                    String packageName = BaobabJsonUtils.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                            BaobabAppManifest.class).packageName();
                    // The framework's own packages are scanned already.
                    if (packageName != null && !packageName.isBlank() && !packageName.startsWith("com.baobab.")) {
                        scanner.scan(packageName);
                    }
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("Cannot read an app manifest on the test classpath: " + unreadable.getMessage(), unreadable);
        }
    }
}
