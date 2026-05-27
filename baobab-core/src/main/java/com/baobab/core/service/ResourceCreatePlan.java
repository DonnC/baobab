package com.baobab.core.service;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.persistence.PreparedInsertStatement;

/**
 * Bundles the logical document prepared during create lifecycle planning with
 * the insert statement derived from that document.
 *
 * @param resource fully prepared logical resource
 * @param insertStatement insert statement that can be executed by the persistence layer
 */
public record ResourceCreatePlan(BaseBResource resource, PreparedInsertStatement insertStatement) {
}
