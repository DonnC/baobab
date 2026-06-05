package com.baobab.core.generator;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import liquibase.Liquibase;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.DirectoryResourceAccessor;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;

@Service
@RequiredArgsConstructor
@Slf4j
public class BaobabMigrationService {

    private final DataSource dataSource;

    public void executeMigration(String changelogPath) {
        log.info("Executing live migration: {}", changelogPath);
        File changelogFile = new File(changelogPath);
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));

            // Use DirectoryResourceAccessor for the parent directory of the changelog
            Liquibase liquibase = new Liquibase(changelogFile.getName(),
                    new DirectoryResourceAccessor(changelogFile.getParentFile()), database);

            liquibase.update(new Contexts(), new LabelExpression());
            log.info("Migration successful for {}", changelogPath);
        } catch (Exception e) {
            log.error("Migration failed for {}: {}", changelogPath, e.getMessage());
            throw new RuntimeException("Live migration failed", e);
        }
    }
}
