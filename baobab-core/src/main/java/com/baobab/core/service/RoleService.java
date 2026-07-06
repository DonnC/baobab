package com.baobab.core.service;

import com.baobab.core.document.Role;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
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
}
