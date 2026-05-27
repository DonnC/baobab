package com.baobab.core.persistence;

import java.util.List;

public record ListQueryPlan(String sql, List<Object> parameters) {
}

