package com.baobab.testapp;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabDocumentListener;
import com.baobab.core.hooks.HookContext;
import com.baobab.testapp.document.Task;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

@Component
public class TaskDocumentListener implements BaobabDocumentListener<Task> {
    @Override
    public void onBeforeValidate(HookContext context) {
        Task task = context.doc(Task.class);
        if (task.getStatus() == null || task.getStatus().isBlank()) task.setStatus("Open");
    }

    @Override
    public void onBeforeSave(HookContext context) {
        Set<String> titles = new HashSet<>();
        Task task = context.doc(Task.class);
        task.getSubTaskItems().forEach(item -> {
            if (task.getDueDate() != null && item.getDueDate() != null && item.getDueDate().isAfter(task.getDueDate())) {
                throw new BaobabValidationException("Sub task due date cannot be after the parent task due date.");
            }
            if (item.getTitle() != null && !titles.add(item.getTitle().trim().toLowerCase())) {
                throw new BaobabValidationException("Sub task titles must be unique within a task.");
            }
        });
    }
}
