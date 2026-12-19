package com.baobab.server.secrets;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecretFieldPolicy;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.server.config.BaobabWorkspaceLocator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Clock;

@Configuration
public class SecretFieldConfiguration {

    @Bean
    @ConditionalOnMissingBean(BaobabSecretKeys.class)
    public BaobabSecretKeys baobabSecretKeys(Environment environment, BaobabWorkspaceLocator locator) {
        return new SiteSecretKeys(environment, locator);
    }

    @Bean
    public BaobabSecrets baobabSecrets(BaobabSecretKeys keys, SecretKeyCheck check) {
        return new BaobabSecrets(keys, Clock.systemUTC(), check::keyUsed);
    }

    @Bean
    public BaobabSecretFieldPolicy baobabSecretFieldPolicy(BResourceRegistry registry) {
        return new BaobabSecretFieldPolicy(registry);
    }
}
