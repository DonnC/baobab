package com.baobab.server.audit;

import com.baobab.core.generator.BaobabMigrationService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;

/** Apply composite audit indexes after normal metadata-driven schema creation. */
@Component
@Order(205)
public class AuditSchemaBootstrapper implements ApplicationRunner {
    private final DataSource dataSource;
    public AuditSchemaBootstrapper(DataSource dataSource) {this.dataSource=dataSource;}
    @Override public void run(ApplicationArguments args) {
        new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged("framework:audit-indexes",
                "com/baobab/core/audit/audit-indexes-changelog.xml",getClass().getClassLoader());
    }
}
