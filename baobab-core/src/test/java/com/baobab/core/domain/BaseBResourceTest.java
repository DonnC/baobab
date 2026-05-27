package com.baobab.core.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BaseBResourceTest {

    @Test
    void shouldRoundTripDynamicValuesInAdditionalData() {
        BaseBResource resource = new BaseBResource();

        resource.setDynamicValue("priority", "High");
        resource.setDynamicValue("estimated_hours", 4);

        assertThat(resource.getDynamicValue("priority")).isEqualTo("High");
        assertThat(resource.getDynamicValue("estimated_hours")).isEqualTo(4);
        assertThat(resource.getAdditionalData())
                .containsEntry("priority", "High")
                .containsEntry("estimated_hours", 4);
    }
}

