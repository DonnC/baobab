package com.baobab.server.authoring;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBaobabDocumentAuthoringStore implements BaobabDocumentAuthoringStore {

    private final Map<String, BaobabDocumentAuthoringRecord> records = new ConcurrentHashMap<>();

    @Override
    public BaobabDocumentAuthoringRecord save(BaobabDocumentAuthoringRecord record) {
        records.put(record.documentType(), record);
        return record;
    }

    @Override
    public Optional<BaobabDocumentAuthoringRecord> find(String documentType) {
        return Optional.ofNullable(records.get(documentType));
    }

    @Override
    public void delete(String documentType) {
        records.remove(documentType);
    }
}
