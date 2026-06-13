package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.SubTaskItem;
import org.springframework.stereotype.Service;

/**
 * Developer-owned service extension for SubTaskItem.
 * Add custom business logic, validation, and hooks here.
 */
@Service
public class SubTaskItemService extends DocumentService<SubTaskItem> {

    public SubTaskItemService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, SubTaskItem.class);
    }

    // Add your custom methods here
}
