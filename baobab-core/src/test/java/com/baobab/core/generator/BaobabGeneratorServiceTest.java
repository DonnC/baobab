package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

public class BaobabGeneratorServiceTest {

    @TempDir
    Path tempDir;

    @Test
    public void testGenerateDocument() throws Exception {
        BaobabMigrationService migrationService = mock(BaobabMigrationService.class);
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry resourceRegistry = configuration.resourceRegistry();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(),
                migrationService,
                resourceRegistry);
        ReflectionTestUtils.setField(generatorService, "projectRoot", tempDir.toString());
        Files.createDirectories(tempDir.resolve("baobab-fleet"));

        // Setup
        BResourceDefinition definition = new BResourceDefinition(
                "Vehicle",
                "Vehicle",
                "fleet",
                "tabVehicle",
                true,
                "VHL-{#####}",
                List.of(
                        new BFieldDefinition("license_plate", "license_plate", "License Plate", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("service_notes", "service_notes", "Service Notes", BFieldType.TEXT,
                                FieldStorage.JSONB, false, null, false, false),
                        new BFieldDefinition("merchant", "merchant", "Merchant", BFieldType.LINK,
                                FieldStorage.PHYSICAL, false, null, false, false, "Merchant"),
                        new BFieldDefinition("service_items", "service_items", "Service Items", BFieldType.TABLE,
                                 FieldStorage.JSONB, false, null, false, false, "ServiceItem"),
                        new BFieldDefinition("fuel_type", "fuel_type", "Fuel Type", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, false, "Petrol", false, true)));
        BResourceDefinition childDefinition = new BResourceDefinition(
                "ServiceItem",
                "Service Item",
                "fleet",
                "tabServiceItem",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("service-item-description", "description", "Description", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true)));
        BResourceDefinition merchantDefinition = new BResourceDefinition(
                "Merchant",
                "Merchant",
                "fleet",
                "tabMerchant",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("merchant-name", "merchant_name", "Merchant Name", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true)));
        resourceRegistry.register(definition);
        resourceRegistry.register(childDefinition);
        resourceRegistry.register(merchantDefinition);

        // Configure generator to use temp directory
        // In a real test, we might need to tweak the projectRoot via Reflection or a
        // TestPropertySource
        // For simplicity, let's assume it picks up the current dir if not set

        // Execute
        generatorService.generate(definition, "com.baobab.fleet", "baobab-fleet");

        // Verify files exist (relative to where the test runs)
        // Since we can't easily change projectRoot in a static way without more setup,
        // we'll look for them in the expected relative paths.

        Path privateFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/document/_Vehicle.java");
        Path publicFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/document/Vehicle.java");
        Path privateServiceFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/service/_VehicleService.java");
        Path publicServiceFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/service/VehicleService.java");

        // Clean up or at least check they are there
        assertThat(Files.exists(privateFile)).isTrue();
        assertThat(Files.exists(publicFile)).isTrue();
        assertThat(Files.exists(privateServiceFile)).isFalse();
        assertThat(Files.exists(publicServiceFile)).isTrue();
        String privateSource = Files.readString(privateFile);
        assertThat(privateSource)
                .contains("extends BaobabDocument")
                .contains("import com.baobab.fleet.document.Merchant;")
                .contains("import com.baobab.fleet.document.ServiceItem;")
                .contains("private String licensePlate;")
                .contains("private UUID merchant;")
                .contains("private Merchant merchantDoc;")
                .contains("private List<ServiceItem> serviceItems = new ArrayList<>();")
                .contains("getServiceNotes()")
                .doesNotContain("syncDataFromTypedFields")
                .doesNotContain("syncTypedFieldsFromData");

        Path changelog = latestChangelog(tempDir.resolve("baobab-fleet/src/main/resources/db/changelog/updates"));
        String changelogSource = Files.readString(changelog);
        assertThat(changelogSource)
                .contains("ON \"tabVehicle\" USING GIN")
                .contains("addColumn tableName=\"tabVehicle\"")
                .contains("column name=\"merchant\" type=\"uuid\"")
                .contains("addForeignKeyConstraint")
                .contains("baseColumnNames=\"merchant\"")
                .contains("referencedTableName=\"tabMerchant\"")
                .contains("referencedColumnNames=\"id\"");
    }

    @Test
    public void shouldGenerateChildTableRelationColumnsAndCascadeForeignKey() throws Exception {
        BaobabMigrationService migrationService = mock(BaobabMigrationService.class);
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry resourceRegistry = configuration.resourceRegistry();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(),
                migrationService,
                resourceRegistry);
        ReflectionTestUtils.setField(generatorService, "projectRoot", tempDir.toString());
        Files.createDirectories(tempDir.resolve("baobab-fleet"));

        BResourceDefinition parentDefinition = new BResourceDefinition(
                "Vehicle",
                "Vehicle",
                "fleet",
                "tabVehicle",
                true,
                "VHL-{#####}",
                List.of(
                        new BFieldDefinition("service_items", "service_items", "Service Items", BFieldType.TABLE,
                                FieldStorage.JSONB, false, null, false, false, "ServiceItem")));
        BResourceDefinition childDefinition = new BResourceDefinition(
                "ServiceItem",
                "Service Item",
                "fleet",
                "tabServiceItem",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("service-item-description", "description", "Description", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true)));
        resourceRegistry.register(parentDefinition);
        resourceRegistry.register(childDefinition);

        generatorService.generate(childDefinition, "com.baobab.fleet", "baobab-fleet");

        Path changelog = latestChangelog(tempDir.resolve("baobab-fleet/src/main/resources/db/changelog/updates"));
        String changelogSource = Files.readString(changelog);
        assertThat(changelogSource)
                .contains("column name=\"parent_id\" type=\"uuid\"")
                .contains("column name=\"parenttype\" type=\"varchar(140)\"")
                .contains("column name=\"parentfield\" type=\"varchar(140)\"")
                .contains("column name=\"idx\" type=\"integer\"")
                .contains("baseTableName=\"tabServiceItem\"")
                .contains("baseColumnNames=\"parent_id\"")
                .contains("referencedTableName=\"tabVehicle\"")
                .contains("onDelete=\"CASCADE\"");
    }

    private Path latestChangelog(Path updatesDir) throws Exception {
        try (Stream<Path> paths = Files.list(updatesDir)) {
            return paths
                    .filter(Files::isRegularFile)
                    .max(Path::compareTo)
                    .orElseThrow();
        }
    }
}
