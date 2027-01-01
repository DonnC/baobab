package com.baobab.core.service;

import com.baobab.core.document.RolePermission;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

import static com.baobab.core.utils.BaobabTextUtils.trimToNull;

@Service
@Slf4j
public class RolePermissionService extends DocumentService<RolePermission> {

    public RolePermissionService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, RolePermission.class);
    }

    @Override
    protected void beforeValidate(RolePermission doc) {
        doc.setModule(trimToNull(doc.getModule()));
        doc.setDocumentType(trimToNull(doc.getDocumentType()));

        if ((doc.getModule() == null || doc.getModule().isBlank())
                && (doc.getDocumentType() == null || doc.getDocumentType().isBlank())) {
            throw new BaobabValidationException("Role Permission must target a Module or a Document.");
        }

        if (doc.getHasAccess() == null) {
            doc.setHasAccess(Boolean.FALSE);
        }
        if (doc.getHasRead() == null) {
            doc.setHasRead(Boolean.FALSE);
        }
        if (doc.getHasWrite() == null) {
            doc.setHasWrite(Boolean.FALSE);
        }
        if (doc.getHasCreate() == null) {
            doc.setHasCreate(Boolean.FALSE);
        }
        if (doc.getCanDesign() == null) {
            doc.setCanDesign(Boolean.FALSE);
        }
        if (doc.getHasDelete() == null) {
            doc.setHasDelete(Boolean.FALSE);
        }
        // Writing or deleting records that cannot be found is not a usable grant.
        if (Boolean.TRUE.equals(doc.getHasWrite()) || Boolean.TRUE.equals(doc.getHasDelete())) {
            doc.setHasRead(Boolean.TRUE);
        }
        // A document rule always names its module, so one target has exactly one rule per role.
        if (doc.getDocumentType() != null) {
            resourceRegistry.find(doc.getDocumentType()).ifPresent(definition -> doc.setModule(definition.module()));
        }
    }

    @Override
    protected void validate(RolePermission doc) {
        if (doc.getRole() == null) {
            throw new BaobabValidationException("Role Permission must name a Role.");
        }
        // Every rule of the role, a page at a time: a role may hold more rules than one page.
        boolean duplicate = BaobabPages.all((filters, order, size) -> baobabDB.getList(RolePermission.class, filters, order, size, 0),
                        List.of(new FilterCriterion("role", SqlFilterOperator.EQ, doc.getRole()))).stream()
                .filter(existing -> !Objects.equals(existing.getId(), doc.getId()))
                .anyMatch(existing -> Objects.equals(existing.getModule(), doc.getModule())
                        && Objects.equals(existing.getDocumentType(), doc.getDocumentType()));
        if (duplicate) {
            String target = doc.getDocumentType() != null ? doc.getDocumentType() : doc.getModule();
            throw new BaobabValidationException("This role already has a permission rule for " + target + ". Edit that rule instead.");
        }
    }
}
