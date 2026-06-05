package com.baobab.core.repository;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Default repository implementation that resolves document metadata first and
 * then delegates execution to {@link BaobabDB}.
 */
@RequiredArgsConstructor
public class MetadataDrivenDocumentRepository implements DocumentRepository<BaseBResource> {

    private final BResourceRegistry resourceRegistry;
    private final BaobabDB baobabDB;

    @Override
    public BaseBResource save(String documentType, BaseBResource document) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return baobabDB.save(definition, document);
    }

    @Override
    public Optional<BaseBResource> findByName(String documentType, String name) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return baobabDB.getDocument(definition, name);
    }

    @Override
    public List<BaseBResource> findAll(String documentType, Map<String, String> filters, int limit, int offset) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return baobabDB.getList(definition, toCriteria(definition, filters), limit, offset);
    }

    @Override
    public boolean exists(String documentType, String name) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return baobabDB.exists(definition, name);
    }

    @Override
    public long count(String documentType, Map<String, String> filters) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        return baobabDB.count(definition, toCriteria(definition, filters));
    }

    private List<FilterCriterion> toCriteria(BResourceDefinition definition, Map<String, String> filters) {
        List<FilterCriterion> criteria = new ArrayList<>();
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            definition.getRequiredField(entry.getKey());
            criteria.add(new FilterCriterion(entry.getKey(), SqlFilterOperator.EQ, entry.getValue()));
        }
        return criteria;
    }
}
