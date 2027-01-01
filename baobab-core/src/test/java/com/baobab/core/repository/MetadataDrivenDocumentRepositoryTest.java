package com.baobab.core.repository;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.TestTaskDefinitionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import org.mockito.ArgumentMatchers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetadataDrivenDocumentRepositoryTest {

    @Test
    void shouldResolveMetadataBeforeDelegatingToBaobabDb() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        BResourceDefinition definition = TestTaskDefinitionFactory.taskDefinition();
        registry.register(definition);
        BaobabDB baobabDB = mock(BaobabDB.class);
        MetadataDrivenDocumentRepository repository = new MetadataDrivenDocumentRepository(registry, baobabDB);
        BaseBResource resource = new BaseBResource();
        resource.setName("TSK-2026-00001");
        when(baobabDB.save(definition, resource)).thenReturn(resource);

        repository.save("Task", resource);

        ArgumentCaptor<BResourceDefinition> definitionCaptor = ArgumentCaptor.forClass(BResourceDefinition.class);
        verify(baobabDB).save(definitionCaptor.capture(), ArgumentMatchers.same(resource));
        assertThat(definitionCaptor.getValue().resourceName()).isEqualTo("Task");
    }
}
