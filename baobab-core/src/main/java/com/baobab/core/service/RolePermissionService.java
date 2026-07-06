package com.baobab.core.service;

import com.baobab.core.document.RolePermission;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RolePermissionService extends DocumentService<RolePermission> {

    public RolePermissionService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, RolePermission.class);
    }

    @Override
    protected void beforeValidate(RolePermission doc) {
        doc.setModule(normalizeOptional(doc.getModule()));
        doc.setDocumentType(normalizeOptional(doc.getDocumentType()));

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
    }

    private String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isBlank() ? null : trimmed;
    }
}
