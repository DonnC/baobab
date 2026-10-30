package com.baobab.server.authoring;

import java.util.Optional;

public interface BaobabDocumentAuthoringStore {

    BaobabDocumentAuthoringRecord save(BaobabDocumentAuthoringRecord record);

    Optional<BaobabDocumentAuthoringRecord> find(String documentType);

    void delete(String documentType);
}
