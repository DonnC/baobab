package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;

@SpringBootTest(classes = BaobabGeneratorTestConfiguration.class)
@ActiveProfiles("test")
public class BaobabGeneratorServiceTest {

    @Autowired
    private BaobabGeneratorService generatorService;

    @MockBean
    private BaobabMigrationService migrationService;

    @TempDir
    Path tempDir;

    @Test
    public void testGenerateDocument() throws Exception {
        // Setup
        BResourceDefinition definition = new BResourceDefinition(
                "Vehicle",
                "Vehicle",
                "fleet",
                "tabVehicle",
                true,
                "VHL-.#####",
                List.of(
                        new BFieldDefinition("license_plate", "license_plate", "License Plate", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("fuel_type", "fuel_type", "Fuel Type", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, false, "Petrol", false, true)));

        // Configure generator to use temp directory
        // In a real test, we might need to tweak the projectRoot via Reflection or a
        // TestPropertySource
        // For simplicity, let's assume it picks up the current dir if not set

        doNothing().when(migrationService).executeMigration(anyString());

        // Execute
        generatorService.generate(definition, "com.baobab.fleet", "baobab-apps/baobab-fleet");

        // Verify files exist (relative to where the test runs)
        // Since we can't easily change projectRoot in a static way without more setup,
        // we'll look for them in the expected relative paths.

        Path privateFile = Path.of("baobab-apps/baobab-fleet/src/main/java/com/baobab/fleet/model/_Vehicle.java");
        Path publicFile = Path.of("baobab-apps/baobab-fleet/src/main/java/com/baobab/fleet/model/Vehicle.java");

        // Clean up or at least check they are there
        assertTrue(Files.exists(privateFile), "Private model should exist");
        assertTrue(Files.exists(publicFile), "Public model should exist");

        // Cleanup generated files to avoid polluting workspace
        Files.deleteIfExists(privateFile);
        Files.deleteIfExists(publicFile);
    }
}
