package com.baobab.core.persistence;

import com.baobab.core.document.AiSettings;
import com.baobab.core.utils.BaobabJsonUtils;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** H2 returns TEXT columns as CLOBs; typed documents must still read them as strings, as on PostgreSQL. */
class BaobabRowMapperClobTest {

    @Test
    void textColumnsReturnedAsClobsMapToStrings() {
        ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
        new BaobabJsonUtils(mapper);
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:clob_mapper;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE settings (id UUID, tenant_id VARCHAR(100), name VARCHAR(140), owner VARCHAR(140), "
                + "docstatus INT, created_at TIMESTAMP, modified_at TIMESTAMP, additional_data CLOB, model VARCHAR(140), api_key TEXT)");
        jdbc.update("INSERT INTO settings VALUES (RANDOM_UUID(), 'default', 'AI Settings', 'admin', 0, NOW(), NOW(), "
                + "'{\"hidden_fields\":\"User.phone\"}', 'gpt-test', 'sealed-value')");

        AiSettings settings = jdbc.queryForObject("SELECT * FROM settings", new BaobabRowMapper<>(AiSettings.class, mapper, null));

        assertThat(settings.getApiKey()).isEqualTo("sealed-value");
        assertThat(settings.getModel()).isEqualTo("gpt-test");
        assertThat(settings.getHiddenFields()).isEqualTo("User.phone");
    }
}
