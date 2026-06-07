package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Task;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

@Service
public class TaskService extends DocumentService<Task> {

    public TaskService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Task.class);
    }

    public Task complete(Task task) {
        task.setStatus("Done");
        if (task.getDueDate() == null) {
            task.setDueDate(LocalDate.now());
        }
        return save(task);
    }
}
