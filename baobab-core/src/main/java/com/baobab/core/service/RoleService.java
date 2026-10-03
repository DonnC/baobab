package com.baobab.core.service;

import com.baobab.core.document.Role;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class RoleService extends DocumentService<Role> {

    public RoleService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Role.class);
    }

    @Override
    protected void beforeValidate(Role doc) {
        if (doc.getRoleName() == null || doc.getRoleName().isBlank()) {
            throw new BaobabValidationException("Role name is required.");
        }
        doc.setRoleName(doc.getRoleName().trim());
        if (doc.getDescription() != null) {
            doc.setDescription(doc.getDescription().trim());
        }
    }

    @Override
    protected void beforeSave(Role doc) {
        if (isSystemManager(doc) && (!BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(doc.getName())
                || !BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(doc.getRoleName()))) {
            throw new BaobabValidationException("The System Manager role cannot be renamed.");
        }
    }

    @Override
    protected void beforeDelete(Role doc) {
        if (isSystemManager(doc)) {
            throw new BaobabValidationException("The System Manager role cannot be deleted.");
        }
    }

    private boolean isSystemManager(Role doc) {
        if (BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(doc.getName())
                || BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(doc.getRoleName())) {
            return true;
        }
        return doc.getId() != null && baobabDB.getDocumentById(resourceRegistry.getRequired("Role"), doc.getId())
                .map(row -> BaobabSecurityService.ROLE_SYSTEM_MANAGER.equals(row.getName())).orElse(false);
    }
}
