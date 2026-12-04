package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup schema sync with many documents, as a server with many apps runs it on every boot.
 * Run with {@code -Dbaobab.scale.documents=300} to measure; the default keeps the suite quick.
 */
class BaobabSchemaSyncScaleTest {

    @TempDir Path workspace;

    @Test
    void anUnchangedBootSkipsEveryDocument() throws Exception {
        int documents = Integer.getInteger("baobab.scale.documents", 40);
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:scale_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry registry = configuration.resourceRegistry();
        List<BResourceDefinition> definitions = new ArrayList<>();
        for (int index = 0; index < documents; index++) {
            BResourceDefinition definition = document(index);
            registry.register(definition);
            definitions.add(definition);
        }
        BaobabGeneratorService generator = new BaobabGeneratorService(
                configuration.freemarkerConfig(), new BaobabMigrationService(dataSource), registry);

        Boot first = boot(generator, definitions);
        Boot unchanged = boot(generator, definitions);
        System.out.printf("Schema sync for %d documents: first boot %d ms (%d changelogs applied), "
                        + "unchanged boot %d ms (%d applied)%n",
                documents, first.millis(), first.applied(), unchanged.millis(), unchanged.applied());

        assertThat(first.applied()).isEqualTo(documents * 2);
        assertThat(unchanged.applied()).isZero();
        assertThat(unchanged.millis()).isLessThan(Math.max(500, first.millis() / 5));

        // Changing one document regenerates that one only.
        BResourceDefinition changed = withExtraField(definitions.get(documents / 2));
        registry.register(changed);
        definitions.set(documents / 2, changed);
        assertThat(boot(generator, definitions).applied()).isEqualTo(2);
    }

    private Boot boot(BaobabGeneratorService generator, List<BResourceDefinition> definitions) {
        long started = System.nanoTime();
        int applied = 0;
        for (BResourceDefinition definition : definitions) {
            if (generator.syncSchema(definition, workspace.resolve("prepare"),
                    BaobabGeneratorService.SchemaSyncOptions.runtimePrepare())) applied++;
        }
        for (BResourceDefinition definition : definitions) {
            if (generator.syncSchema(definition, workspace.resolve("relations"),
                    BaobabGeneratorService.SchemaSyncOptions.runtimeRelations())) applied++;
        }
        return new Boot((System.nanoTime() - started) / 1_000_000, applied);
    }

    private static BResourceDefinition document(int index) {
        List<BFieldDefinition> fields = new ArrayList<>(List.of(
                field("title", BFieldType.DATA, FieldStorage.PHYSICAL),
                field("status", BFieldType.SELECT, FieldStorage.PHYSICAL),
                field("amount", BFieldType.CURRENCY, FieldStorage.PHYSICAL),
                field("due_date", BFieldType.DATE, FieldStorage.PHYSICAL),
                field("notes", BFieldType.TEXT, FieldStorage.JSONB)));
        if (index > 0) {
            fields.add(new BFieldDefinition("parent", "parent", "Parent", BFieldType.LINK,
                    FieldStorage.PHYSICAL, false, null, false, false, name(index - 1)));
        }
        return new BResourceDefinition(name(index), name(index), "scale", "tab" + name(index), true, "UUID", fields);
    }

    private static BResourceDefinition withExtraField(BResourceDefinition definition) {
        List<BFieldDefinition> fields = new ArrayList<>(definition.fields());
        fields.add(field("reference", BFieldType.DATA, FieldStorage.PHYSICAL));
        return new BResourceDefinition(definition.resourceName(), definition.resourceLabel(), definition.module(),
                definition.tableName(), true, "UUID", fields);
    }

    private static BFieldDefinition field(String name, BFieldType type, FieldStorage storage) {
        return new BFieldDefinition(name, name, name, type, storage, false, null, false, false);
    }

    private static String name(int index) {
        return "ScaleDoc" + index;
    }

    private record Boot(long millis, int applied) {
    }
}
