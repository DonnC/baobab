package com.baobab.core.generator;

import com.baobab.core.exception.BaobabPersistenceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import liquibase.Liquibase;
import liquibase.Scope;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.DirectoryResourceAccessor;
import liquibase.ui.LoggerUIService;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

@Service
@RequiredArgsConstructor
@Slf4j
public class BaobabMigrationService {

    private final DataSource dataSource;

    public void executeMigration(String changelogPath) {
        File changelogFile = new File(changelogPath);
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));

            // Use DirectoryResourceAccessor for the parent directory of the changelog
            Liquibase liquibase = new Liquibase(changelogFile.getName(),
                    new DirectoryResourceAccessor(changelogFile.getParentFile()), database);

            LoggerUIService uiService = new LoggerUIService();
            uiService.setStandardLogLevel(Level.FINE);
            uiService.setErrorLogLevel(Level.WARNING);
            Scope.child(
                    Map.of(Scope.Attr.ui.name(), uiService),
                    () -> liquibase.update(new Contexts(), new LabelExpression()));
        } catch (Exception e) {
            log.error("Migration failed for {}: {}", changelogFile.getName(), e.getMessage());
            throw new BaobabPersistenceException("Live migration failed for " + changelogPath, e);
        }
    }

    public List<String> getExistingColumns(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            List<String> columns = new ArrayList<>();
            try (ResultSet resultSet = metaData.getColumns(null, null, tableName, null)) {
                while (resultSet.next()) {
                    columns.add(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
            if (!columns.isEmpty()) {
                return List.copyOf(columns);
            }
            try (ResultSet resultSet = metaData.getColumns(null, null, tableName.toUpperCase(Locale.ROOT), null)) {
                while (resultSet.next()) {
                    columns.add(resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
            return List.copyOf(columns);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect columns for " + tableName, exception);
        }
    }

    public Set<String> getExistingForeignKeys(String tableName) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Set<String> foreignKeys = new HashSet<>();
            try (ResultSet resultSet = metaData.getImportedKeys(null, null, tableName)) {
                while (resultSet.next()) {
                    foreignKeys.add(resultSet.getString("FK_NAME").toLowerCase(Locale.ROOT));
                }
            }
            if (!foreignKeys.isEmpty()) {
                return Set.copyOf(foreignKeys);
            }
            try (ResultSet resultSet = metaData.getImportedKeys(null, null, tableName.toUpperCase(Locale.ROOT))) {
                while (resultSet.next()) {
                    foreignKeys.add(resultSet.getString("FK_NAME").toLowerCase(Locale.ROOT));
                }
            }
            return Set.copyOf(foreignKeys);
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to inspect foreign keys for " + tableName, exception);
        }
    }

    public String databaseShortName() {
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            return database.getShortName();
        } catch (Exception exception) {
            throw new BaobabPersistenceException("Failed to resolve database type", exception);
        }
    }
}
