package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Tasker;
import org.springframework.stereotype.Service;

/**
 * Developer-owned service extension for Tasker.
 * Add custom business logic, validation, and hooks here.
 */
@Service
public class TaskerService extends DocumentService<Tasker> {

    public TaskerService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Tasker.class);
    }

    // Add your custom methods here
}
