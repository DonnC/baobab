package com.baobab.core.persistence;

import java.util.List;

/**
 * Immutable insert statement prepared from resource metadata and a logical document.
 *
 * <p>The statement is separated from immediate JDBC execution so the framework can
 * inspect, test, and log the persistence plan before touching the database. This
 * keeps the runtime explicit and supports the Baobab rule that metadata-driven
 * behavior should remain predictable rather than opaque.</p>
 *
 * @param sql prepared insert SQL with positional parameters
 * @param parameters ordered parameter list matching the SQL placeholders
 */
public record PreparedInsertStatement(String sql, List<Object> parameters) {
}

