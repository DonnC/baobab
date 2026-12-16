package com.baobab.testapp;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.testapp.document.Task;
import org.springframework.stereotype.Service;

@Service
public class TaskService extends DocumentService<Task> {
    public TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Task.class);
    }
}
