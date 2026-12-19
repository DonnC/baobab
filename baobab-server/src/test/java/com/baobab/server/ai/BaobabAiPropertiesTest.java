package com.baobab.server.ai;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabAiPropertiesTest {

    @Test
    void theDocumentedEnvironmentVariablesBind() {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource("env", Map.of(
                "BAOBAB_AI_API_KEY", "from-env", "BAOBAB_AI_ENABLED", "false", "BAOBAB_AI_BASE_URL", "http://localhost:11434/v1")));

        BaobabAiProperties properties = new Binder(ConfigurationPropertySources.from(sources))
                .bind("baobab.ai", BaobabAiProperties.class).get();

        assertThat(properties.getApiKey()).isEqualTo("from-env");
        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.getBaseUrl()).isEqualTo("http://localhost:11434/v1");
        assertThat(properties.toString()).doesNotContain("from-env");
    }
}
