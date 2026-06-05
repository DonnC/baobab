package com.baobab.core.repository;

import com.baobab.core.document.Document;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Repository boundary for Baobab documents.
 *
 * <p>This interface is intentionally document-oriented rather than table- or
 * entity-oriented. Implementations are expected to respect metadata and tenant
 * safety by delegating to Baobab-controlled persistence infrastructure.</p>
 */
public interface DocumentRepository<T extends Document> {

    T save(String documentType, T document);

    Optional<T> findByName(String documentType, String name);

    List<T> findAll(String documentType, Map<String, String> filters, int limit, int offset);

    boolean exists(String documentType, String name);

    long count(String documentType, Map<String, String> filters);
}
