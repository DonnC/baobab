package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Project;
import org.springframework.stereotype.Service;

@Service
public class ProjectService extends DocumentService<Project> {

    public ProjectService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Project.class);
    }
}
