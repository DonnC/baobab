package com.baobab.server.authoring;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBaobabDocTypeAuthoringStore implements BaobabDocTypeAuthoringStore {

    private final Map<String, BaobabDocTypeAuthoringRecord> records = new ConcurrentHashMap<>();

    @Override
    public BaobabDocTypeAuthoringRecord save(BaobabDocTypeAuthoringRecord record) {
        records.put(record.documentType(), record);
        return record;
    }

    @Override
    public Optional<BaobabDocTypeAuthoringRecord> find(String documentType) {
        return Optional.ofNullable(records.get(documentType));
    }

    @Override
    public void delete(String documentType) {
        records.remove(documentType);
    }
}
