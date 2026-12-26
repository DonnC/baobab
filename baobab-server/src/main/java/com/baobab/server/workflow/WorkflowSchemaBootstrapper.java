package com.baobab.server.workflow;

import com.baobab.core.generator.BaobabMigrationService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

/** The workflow indexes: My approvals by pool key, one instance per record, one decision per request key. */
@Component
@Order(206)
class WorkflowSchemaBootstrapper implements ApplicationRunner {
    private final DataSource dataSource;

    WorkflowSchemaBootstrapper(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged("framework:workflow-indexes",
                "com/baobab/core/workflow/workflow-indexes-changelog.xml", getClass().getClassLoader());
    }
}
