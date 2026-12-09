package com.baobab.server.authoring;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A core document's metadata and its form definition must store each field the same way. The form definition is
 * applied after the metadata at start-up, so a disagreement writes values to one place and later reads them from
 * the other.
 */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
class CoreDocumentStorageConsistencyTest {

    @Autowired private BResourceRegistry registry;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void metadataAndFormDefinitionsStoreEveryFieldAlike() throws Exception {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:/baobab/metadata/*.bresource.json");
        assertFalse(files.length == 0);
        List<String> mismatches = new ArrayList<>();
        for (Resource file : files) {
            BResourceDefinition declared = objectMapper.readValue(file.getInputStream(), BResourceDefinition.class);
            BResourceDefinition running = registry.find(declared.resourceName()).orElseThrow();
            for (BFieldDefinition field : declared.fields()) {
                running.fields().stream().filter(candidate -> candidate.fieldname().equals(field.fieldname())).findFirst()
                        .filter(candidate -> candidate.storage() != field.storage())
                        .ifPresent(candidate -> mismatches.add(declared.resourceName() + "." + field.fieldname()
                                + ": metadata " + field.storage() + ", running " + candidate.storage()));
            }
        }
        assertEquals(List.of(), mismatches);
    }
}
