package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A number field keeps the decimal places it is given, and changing them keeps the stored values. */
class DecimalPlacesTest {
    @TempDir
    Path workspace;

    private static BResourceDefinition rates(Integer places) {
        return new BResourceDefinition("FxRate", "FX Rate", "fx", "tabFxRate", true, "UUID", List.of(
                new BFieldDefinition("rate", "rate", "Rate", BFieldType.FLOAT, FieldStorage.PHYSICAL, false, null, false, true,
                        null, false, null, false, places)));
    }

    @Test
    void sixPlacesAreKeptAndChangingThemKeepsTheValue() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:places_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry registry = configuration.resourceRegistry();
        BaobabMigrationService migrations = new BaobabMigrationService(dataSource);
        BaobabGeneratorService generator = new BaobabGeneratorService(configuration.freemarkerConfig(), migrations, registry);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        registry.register(rates(6));
        generator.syncSchema(rates(6), workspace, BaobabGeneratorService.SchemaSyncOptions.runtimePrepare());
        jdbc.update("INSERT INTO tabFxRate (id, name, tenant_id, created_at, modified_at, docstatus, version, additional_data, rate)"
                + " VALUES (?, 'usd', 'default', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 1, '{}', 1.234567)", UUID.randomUUID());
        assertThat(jdbc.queryForObject("SELECT rate FROM tabFxRate", BigDecimal.class)).isEqualByComparingTo("1.234567");
        assertThat(migrations.getExistingDecimalScales("tabFxRate")).containsEntry("rate", 6);

        // Fewer places alter the column in place: the value is rounded, not lost.
        registry.register(rates(4));
        generator.syncSchema(rates(4), workspace, BaobabGeneratorService.SchemaSyncOptions.runtimePrepare());
        assertThat(migrations.getExistingDecimalScales("tabFxRate")).containsEntry("rate", 4);
        assertThat(jdbc.queryForObject("SELECT rate FROM tabFxRate", BigDecimal.class)).isEqualByComparingTo("1.2346");
    }

    @Test
    void placesStayBetweenZeroAndNine() {
        assertThat(rates(null).getRequiredField("rate").decimals()).isEqualTo(2);
        assertThatThrownBy(() -> rates(10)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("from 0 to 9");
    }
}
