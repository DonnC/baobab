package com.baobab.server.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class BaobabConnectionPoolTest {
    @Test
    void createsConfigurableBoundedPool() {
        var properties = new BaobabDataSourceProperties();
        properties.setUrl("jdbc:h2:mem:pool_test");
        properties.setUsername("sa");
        properties.setPassword("");
        properties.setMaximumPoolSize(4);
        properties.setMinimumIdle(1);
        var locator = mock(BaobabWorkspaceLocator.class);
        when(locator.resolveJdbcUrl(properties.getUrl())).thenReturn(properties.getUrl());
        try (var pool = (HikariDataSource) new BaobabCoreConfiguration().baobabDataSource(properties, locator)) {
            assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
            assertThat(pool.getMinimumIdle()).isEqualTo(1);
            assertThat(pool.getJdbcUrl()).isEqualTo(properties.getUrl());
        }
    }
}
