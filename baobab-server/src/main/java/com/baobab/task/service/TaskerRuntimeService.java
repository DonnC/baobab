package com.baobab.task.service;

import com.baobab.task.document.TaskerRuntime;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for TaskerRuntime.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class TaskerRuntimeService extends DocumentService<TaskerRuntime> {

    public TaskerRuntimeService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, TaskerRuntime.class);
    }
}
