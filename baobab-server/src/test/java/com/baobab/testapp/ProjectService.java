package com.baobab.testapp;

import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.testapp.document.Project;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class ProjectService extends DocumentService<Project> {
    public ProjectService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Project.class);
    }

    /** An action only roles granted {@code activate} may run. */
    @BaobabMethod(permission = "activate")
    public Map<String, Object> activateFromDesk(Project project, Map<String, Object> args) {
        project.setStatus("Active");
        Project saved = save(project);
        return Map.of("name", saved.getName(), "status", saved.getStatus());
    }
}
