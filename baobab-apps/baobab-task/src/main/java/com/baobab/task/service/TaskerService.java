package com.baobab.task.service;

import com.baobab.core.service.BaseDocumentService;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Primary;

/**
 * Developer-owned service extension for Tasker.
 * Add custom business logic, validation, and hooks here.
 */
@Service
@Primary
public class TaskerService extends _TaskerService {

    public TaskerService(BaseDocumentService baseService) {
        super(baseService);
    }

    // Add your custom methods here
}
