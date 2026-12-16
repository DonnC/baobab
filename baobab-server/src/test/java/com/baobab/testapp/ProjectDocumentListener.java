package com.baobab.testapp;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabDocumentListener;
import com.baobab.core.hooks.HookContext;
import com.baobab.testapp.document.Project;
import org.springframework.stereotype.Component;

@Component
public class ProjectDocumentListener implements BaobabDocumentListener<Project> {
    @Override
    public void onBeforeValidate(HookContext context) {
        Project project = context.doc(Project.class);
        if (project.getStatus() == null || project.getStatus().isBlank()) project.setStatus("Draft");
    }

    @Override
    public void onBeforeSave(HookContext context) {
        Project project = context.doc(Project.class);
        if (project.getStartDate() != null && project.getEndDate() != null
                && project.getEndDate().isBefore(project.getStartDate())) {
            throw new BaobabValidationException("Project end date cannot be before the start date.");
        }
    }
}
