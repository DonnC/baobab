package com.baobab.core.service;

import com.baobab.core.document.RolePermission;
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
}
