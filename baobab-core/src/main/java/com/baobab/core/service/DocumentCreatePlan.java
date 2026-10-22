package com.baobab.core.service;

import com.baobab.core.document.Document;
import com.baobab.core.persistence.PreparedInsertStatement;

/**
 * Bundles the logical document prepared during create lifecycle planning with
 * the insert statement derived from that document.
 *
 * @param document fully prepared logical document
 * @param insertStatement insert statement that can be executed by the persistence layer
 */
public record DocumentCreatePlan(Document document, PreparedInsertStatement insertStatement) {
}
