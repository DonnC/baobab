package com.baobab.task.service;

import com.baobab.core.service.BaseDocumentService;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Primary;

/**
 * Developer-owned service extension for SubTaskItem.
 * Add custom business logic, validation, and hooks here.
 */
@Service
@Primary
public class SubTaskItemService extends _SubTaskItemService {

    public SubTaskItemService(BaseDocumentService baseService) {
        super(baseService);
    }

    // Add your custom methods here
}
