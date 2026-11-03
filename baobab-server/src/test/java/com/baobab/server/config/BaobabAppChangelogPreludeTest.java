package com.baobab.server.config;

import com.baobab.core.generator.BaobabMigrationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.mockito.Mockito.*;

class BaobabAppChangelogPreludeTest {
    @TempDir Path root;
    @Test void executesCompiledDeploymentMigrationsWithoutSourceDirectory() throws Exception {
        Path directory = root.resolve("db/changelog/updates");
        Files.createDirectories(directory);
        Path history = directory.resolve("001.xml");
        Files.writeString(history, "history");
        var loader = mock(WorkspaceAppResourceLoader.class);
        var migrations = mock(BaobabMigrationService.class);
        when(loader.installedAppModules()).thenReturn(List.of(new WorkspaceAppResourceLoader.InstalledAppModule(null, root, List.of(history))));
        new BaobabAppChangelogBootstrapper(loader, migrations).run(null);
        verify(migrations).executeMigrationIfChanged("app/" + root.getFileName() + "/001.xml", history.toString());
    }
    @Test void executesExplicitCompatibilityPreludeBeforeUnmodifiedHistory() throws Exception {
        Path directory = root.resolve("src/main/resources/db/changelog/updates");
        Files.createDirectories(directory);
        Path history = directory.resolve("20260101.xml");
        Files.writeString(history, "history");
        Path prelude = directory.getParent().resolve("postgresql-bootstrap.xml");
        Files.writeString(prelude, "prelude");
        var loader = mock(WorkspaceAppResourceLoader.class);
        var migrations = mock(BaobabMigrationService.class);
        when(loader.installedAppModules()).thenReturn(List.of(new WorkspaceAppResourceLoader.InstalledAppModule(null, root, List.of(history))));
        new BaobabAppChangelogBootstrapper(loader, migrations).run(null);
        var order = inOrder(migrations);
        order.verify(migrations).executeMigrationIfChanged(
                "app/" + root.getFileName() + "/postgresql-bootstrap.xml", prelude.toString());
        order.verify(migrations).executeMigrationIfChanged("app/" + root.getFileName() + "/20260101.xml", history.toString());
    }
}
