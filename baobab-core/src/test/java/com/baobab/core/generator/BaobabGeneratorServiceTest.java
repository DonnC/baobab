package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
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
                // Same-package documents need no import, and only types the fields use are imported.
                .doesNotContain("import com.baobab.fleet.document.")
                .doesNotContain("import java.math.BigDecimal;")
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

    @Test
    public void shouldGiveAChildSharedByTwoParentsItsColumnsWithoutASingleParentForeignKey() throws Exception {
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry resourceRegistry = configuration.resourceRegistry();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(), mock(BaobabMigrationService.class), resourceRegistry);
        ReflectionTestUtils.setField(generatorService, "projectRoot", tempDir.toString());
        Files.createDirectories(tempDir.resolve("baobab-stock"));

        for (String parent : List.of("StockReceipt", "StockIssue")) {
            resourceRegistry.register(new BResourceDefinition(parent, parent, "stock", "tab" + parent, true, "UUID",
                    List.of(new BFieldDefinition("ranges", "ranges", "Ranges", BFieldType.TABLE,
                            FieldStorage.JSONB, false, null, false, false, "SerialRange"))));
        }
        BResourceDefinition child = new BResourceDefinition("SerialRange", "Serial Range", "stock", "tabSerialRange",
                true, "UUID", List.of(new BFieldDefinition("serial-from", "serial_from", "From", BFieldType.DATA,
                        FieldStorage.PHYSICAL, true, null, false, true)));
        resourceRegistry.register(child);

        generatorService.generate(child, "com.example.stock", "baobab-stock");

        String changelogSource = Files.readString(
                latestChangelog(tempDir.resolve("baobab-stock/src/main/resources/db/changelog/updates")));
        assertThat(changelogSource)
                .contains("column name=\"parent_id\" type=\"uuid\"")
                .contains("column name=\"parenttype\" type=\"varchar(140)\"")
                .doesNotContain("fk_serialrange_parent");
    }

    @Test
    public void shouldSyncAChildAgainOnceAParentNamesIt() throws Exception {
        BaobabMigrationService migrationService = mock(BaobabMigrationService.class);
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BResourceRegistry resourceRegistry = configuration.resourceRegistry();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(), migrationService, resourceRegistry);
        BResourceDefinition child = new BResourceDefinition("SerialRange", "Serial Range", "stock", "tabSerialRange",
                true, "UUID", List.of(new BFieldDefinition("serial-from", "serial_from", "From", BFieldType.DATA,
                        FieldStorage.PHYSICAL, true, null, false, true)));
        resourceRegistry.register(child);
        ArgumentCaptor<String> inputs = ArgumentCaptor.forClass(String.class);
        Mockito.when(migrationService.alreadyApplied(ArgumentMatchers.anyString(), inputs.capture()))
                .thenReturn(true);

        generatorService.syncSchema(child, tempDir, BaobabGeneratorService.SchemaSyncOptions.runtimePrepare());
        resourceRegistry.register(new BResourceDefinition("StockReceipt", "Stock Receipt", "stock", "tabStockReceipt",
                true, "UUID", List.of(new BFieldDefinition("ranges", "ranges", "Ranges", BFieldType.TABLE,
                        FieldStorage.JSONB, false, null, false, false, "SerialRange"))));
        generatorService.syncSchema(child, tempDir, BaobabGeneratorService.SchemaSyncOptions.runtimePrepare());

        assertThat(inputs.getAllValues()).hasSize(2);
        assertThat(inputs.getAllValues().get(1)).isNotEqualTo(inputs.getAllValues().get(0))
                .contains("StockReceipt.ranges");
    }

    @Test
    public void shouldNotAddAChangelogToTheAppWhenTheTableAlreadyMatches() throws Exception {
        BaobabMigrationService migrationService = mock(BaobabMigrationService.class);
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(), migrationService, configuration.resourceRegistry());
        ReflectionTestUtils.setField(generatorService, "projectRoot", tempDir.toString());
        Files.createDirectories(tempDir.resolve("baobab-stock"));
        BResourceDefinition depot = new BResourceDefinition("Depot", "Depot", "stock", "tabDepot", true, "UUID",
                List.of(new BFieldDefinition("depot_code", "depot_code", "Depot Code", BFieldType.DATA,
                        FieldStorage.PHYSICAL, true, null, false, true)));
        Mockito.when(migrationService.getExistingColumns("tabDepot")).thenReturn(List.of(
                "id", "name", "tenant_id", "owner", "created_at", "modified_at", "created_by", "modified_by",
                "docstatus", "version", "additional_data", "depot_code"));
        Mockito.when(migrationService.getExistingColumnTypes("tabDepot")).thenReturn(Map.of("depot_code", "text"));

        generatorService.generate(depot, "com.example.stock", "baobab-stock");

        Path updates = tempDir.resolve("baobab-stock/src/main/resources/db/changelog/updates");
        assertThat(!Files.exists(updates) || Files.list(updates).findAny().isEmpty()).isTrue();
        assertThat(tempDir.resolve("baobab-stock/src/main/java/com/example/stock/document/_Depot.java")).exists();
        Mockito.verify(migrationService, Mockito.never()).executeMigration(ArgumentMatchers.anyString());
    }

    @Test
    public void aCoreDocumentGetsItsClassesInBaobabCoreAndNoServiceOrChangelog() throws Exception {
        BaobabGeneratorTestConfiguration configuration = new BaobabGeneratorTestConfiguration();
        BaobabGeneratorService generatorService = new BaobabGeneratorService(
                configuration.freemarkerConfig(), mock(BaobabMigrationService.class), configuration.resourceRegistry());
        ReflectionTestUtils.setField(generatorService, "projectRoot", tempDir.toString());
        Files.createDirectories(tempDir.resolve("baobab-core"));
        BResourceDefinition notice = new BResourceDefinition("Notice", "Notice", "core", "tabNotice", true, "UUID",
                List.of(new BFieldDefinition("subject", "subject", "Subject", BFieldType.DATA,
                        FieldStorage.JSONB, false, null, false, false)));
        Path documents = tempDir.resolve("baobab-core/src/main/java/com/baobab/core/document");
        Files.createDirectories(documents);
        Files.writeString(documents.resolve("Notice.java"), "// kept");

        generatorService.generateCoreDocument(notice);

        assertThat(Files.readString(documents.resolve("_Notice.java"))).contains("package com.baobab.core.document;", "class _Notice");
        assertThat(Files.readString(documents.resolve("Notice.java"))).isEqualTo("// kept");
        assertThat(tempDir.resolve("baobab-core/src/main/java/com/baobab/core/service")).doesNotExist();
        assertThat(tempDir.resolve("baobab-core/src/main/resources/db")).doesNotExist();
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
