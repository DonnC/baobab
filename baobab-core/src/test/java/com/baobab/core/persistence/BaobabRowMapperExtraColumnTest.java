package com.baobab.core.persistence;

import com.baobab.core.document.AiSettings;
import com.baobab.core.utils.BaobabJsonUtils;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A column the Java class has no property for, such as a field added after the class was generated, is kept in the
 * data map. Before, it was dropped, so loading a record and saving it again emptied that column.
 */
class BaobabRowMapperExtraColumnTest {

    @Test
    void columnsWithoutAPropertyAreKept() {
        ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
        new BaobabJsonUtils(mapper);
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:extra_column_mapper;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE settings (id UUID, tenant_id VARCHAR(100), name VARCHAR(140), owner VARCHAR(140), "
                + "docstatus INT, created_at TIMESTAMP, modified_at TIMESTAMP, additional_data CLOB, model VARCHAR(140), "
                + "sponsor VARCHAR(140), cf_region VARCHAR(140))");
        jdbc.update("INSERT INTO settings VALUES (RANDOM_UUID(), 'default', 'AI Settings', 'admin', 0, NOW(), NOW(), "
                + "'{}', 'gpt-test', 'chipo@example.org', 'North')");

        AiSettings settings = jdbc.queryForObject("SELECT * FROM settings", new BaobabRowMapper<>(AiSettings.class, mapper, null));

        assertThat(settings.getModel()).isEqualTo("gpt-test");
        assertThat(settings.getData()).containsEntry("sponsor", "chipo@example.org").containsEntry("cf_region", "North");
        assertThat(settings.fieldValue("sponsor", String.class)).isEqualTo("chipo@example.org");
    }
}
