package com.baobab.core.module;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabAppManifestTest {

    @Test
    void shouldPreserveDependenciesAndIdentity() {
        BaobabAppManifest manifest = new BaobabAppManifest(
                "task",
                "baobab-testapp",
                "Task",
                "com.baobab.testapp",
                "baobab-testapp",
                "0.1.0",
                "1",
                List.of("baobab-core"),
                true,
                true,
                "Baobab Team",
                "Task proof-of-concept app."
        );

        assertThat(manifest.appId()).isEqualTo("task");
        assertThat(manifest.dependencies()).containsExactly("baobab-core");
        assertThat(manifest.enabled()).isTrue();
    }
}

