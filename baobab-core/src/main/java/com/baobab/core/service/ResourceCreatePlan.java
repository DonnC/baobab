package com.baobab.core.service;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.persistence.PreparedInsertStatement;

/**
 * Deprecated compatibility wrapper for the earlier resource-centric create plan name.
 */
@Deprecated(forRemoval = false)
public record ResourceCreatePlan(BaseBResource resource, PreparedInsertStatement insertStatement) {

    public static ResourceCreatePlan from(DocumentCreatePlan plan) {
        return new ResourceCreatePlan((BaseBResource) plan.document(), plan.insertStatement());
    }
}
