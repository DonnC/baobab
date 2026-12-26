package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegistryOwnershipTest {
    private static BResourceDefinition customer(String module, String label) {
        return new BResourceDefinition("Customer", label, module, "tabCustomer", true, "hash", false, false, false, null, List.of());
    }

    @Test
    void aSecondAppCannotTakeOverADocumentTypeName() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(customer("sales", "Customer"));
        assertThatThrownBy(() -> registry.register(customer("support", "Client")))
                .isInstanceOf(BaobabConfigurationException.class)
                .hasMessageContaining("sales").hasMessageContaining("support");
        assertThat(registry.getRequired("Customer").module()).isEqualTo("sales");
    }

    @Test
    void theOwningAppCanRefreshItsOwnType() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(customer("sales", "Customer"));
        registry.register(customer("Sales", "Client"));
        assertThat(registry.getRequired("Customer").resourceLabel()).isEqualTo("Client");
    }
}
