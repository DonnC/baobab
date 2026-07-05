package com.baobab.task.service;

import com.baobab.task.document.Taskdon;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Custom Service class for Taskdon.
 * Add document-level business logic here.
 */
@Service
@Slf4j
public class TaskdonService extends DocumentService<Taskdon> {

    public TaskdonService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Taskdon.class);
    }
}
