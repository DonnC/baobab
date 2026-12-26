package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class FrameworkJdbcPersistenceAdapter implements DocumentPersistenceAdapter {

    public static final String KEY = "framework-postgres";

    private final BaobabDB baobabDB;

    public FrameworkJdbcPersistenceAdapter(BaobabDB baobabDB) {
        this.baobabDB = baobabDB;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document) {
        return documentClass.cast(baobabDB.save(definition, document));
    }

    @Override
    public <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> documentClass, String name) {
        if (documentClass == BaobabDocument.class) {
            return baobabDB.getDocument(definition, name).map(documentClass::cast);
        }
        return Optional.ofNullable(baobabDB.get(documentClass, name));
    }

    @Override
    public <T extends BaobabDocument> Optional<T> findById(BResourceDefinition definition, Class<T> documentClass, UUID id) {
        if (documentClass == BaobabDocument.class) {
            return baobabDB.getDocumentById(definition, id).map(documentClass::cast);
        }
        return Optional.ofNullable(baobabDB.getById(documentClass, id));
    }

    @Override
    public <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            int limit,
            int offset) {
        if (documentClass == BaobabDocument.class) {
            @SuppressWarnings("unchecked")
            List<T> results = (List<T>) baobabDB.getList(definition, filters, limit, offset);
            return results;
        }
        return baobabDB.getList(documentClass, filters, limit, offset);
    }

    @Override
    public <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            ListOrder order,
            int limit,
            int offset) {
        if (documentClass == BaobabDocument.class) {
            @SuppressWarnings("unchecked")
            List<T> results = (List<T>) baobabDB.getList(definition, filters, order, limit, offset);
            return results;
        }
        return baobabDB.getList(documentClass, filters, order, limit, offset);
    }

    @Override
    public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name) {
        baobabDB.delete(definition, name);
    }

    @Override
    public java.util.OptionalLong count(BResourceDefinition definition, List<FilterCriterion> filters) {
        return java.util.OptionalLong.of(baobabDB.countMatching(definition, filters));
    }

    @Override
    public java.util.OptionalLong countUpTo(BResourceDefinition definition, List<FilterCriterion> filters, int cap) {
        return java.util.OptionalLong.of(baobabDB.countMatching(definition, filters, cap));
    }
}
