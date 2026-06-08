package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

public class BaobabGeneratorServiceTest {

    @TempDir
    Path tempDir;

    @Test
    public void testGenerateDocument() throws Exception {
        BaobabMigrationService migrationService = mock(BaobabMigrationService.class);
        BaobabGeneratorService generatorService = new BaobabGeneratorTestConfiguration()
                .baobabGeneratorService(new BaobabGeneratorTestConfiguration().freemarkerConfig(), migrationService);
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

        // Configure generator to use temp directory
        // In a real test, we might need to tweak the projectRoot via Reflection or a
        // TestPropertySource
        // For simplicity, let's assume it picks up the current dir if not set

        // Execute
        generatorService.generate(definition, "com.baobab.fleet", "baobab-fleet");

        // Verify files exist (relative to where the test runs)
        // Since we can't easily change projectRoot in a static way without more setup,
        // we'll look for them in the expected relative paths.

        Path privateFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/model/_Vehicle.java");
        Path publicFile = tempDir.resolve("baobab-fleet/src/main/java/com/baobab/fleet/model/Vehicle.java");

        // Clean up or at least check they are there
        assertThat(Files.exists(privateFile)).isTrue();
        assertThat(Files.exists(publicFile)).isTrue();
        String privateSource = Files.readString(privateFile);
        assertThat(privateSource)
                .contains("extends OrgDocument")
                .contains("private String licensePlate;")
                .contains("private String merchant;")
                .contains("private Merchant merchantDoc;")
                .contains("private List<ServiceItem> serviceItems = new ArrayList<>();")
                .contains("getServiceNotes()")
                .doesNotContain("syncDataFromTypedFields")
                .doesNotContain("syncTypedFieldsFromData");
    }
}
