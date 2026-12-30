package com.baobab.server.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AiProcessingTest {
    @Test
    void aModelOnALocalOrPrivateAddressIsOnTheNetwork() {
        assertThat(AiProcessing.local("http://localhost:11434/v1")).isTrue();
        assertThat(AiProcessing.local("http://127.0.0.1:8000")).isTrue();
        assertThat(AiProcessing.local("http://10.2.3.4/v1")).isTrue();
        assertThat(AiProcessing.local("http://192.168.1.20:11434")).isTrue();
        assertThat(AiProcessing.local("http://gpu.internal/v1")).isTrue();
        assertThat(AiProcessing.local("https://api.openai.com/v1")).isFalse();
        assertThat(AiProcessing.local("https://8.8.8.8/v1")).isFalse();
        assertThat(AiProcessing.local("")).isFalse();
        assertThat(AiProcessing.local(null)).isFalse();
        assertThat(AiProcessing.local("not a url")).isFalse();
    }
}
