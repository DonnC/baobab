package com.baobab.server.authoring;

import java.util.Optional;

public interface BaobabDocTypeAuthoringStore {

    BaobabDocTypeAuthoringRecord save(BaobabDocTypeAuthoringRecord record);

    Optional<BaobabDocTypeAuthoringRecord> find(String documentType);

    void delete(String documentType);
}
