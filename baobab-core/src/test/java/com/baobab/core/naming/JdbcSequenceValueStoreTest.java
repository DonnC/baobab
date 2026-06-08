package com.baobab.core.naming;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcSequenceValueStoreTest {

    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:baobab_naming_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @Test
    void shouldPersistSequenceAcrossStoreInstances() {
        SequenceScope scope = SequenceScope.builder()
                .tenantId("tenant-a")
                .resourceName("Task")
                .resolvedPrefix("TSK-2026-06-")
                .digits(4)
                .build();

        JdbcSequenceValueStore first = new JdbcSequenceValueStore(jdbcTemplate);
        JdbcSequenceValueStore second = new JdbcSequenceValueStore(jdbcTemplate);

        assertThat(first.nextValue(scope)).isEqualTo(1L);
        assertThat(second.nextValue(scope)).isEqualTo(2L);
    }
}
