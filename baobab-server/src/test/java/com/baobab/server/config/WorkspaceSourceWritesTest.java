package com.baobab.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The format {@code baobab dev} reads: one {@code <sha-256 or -> <tab> <absolute path>} line per write. */
class WorkspaceSourceWritesTest {

    @TempDir
    Path workspace;

    @Test
    void listsEachWriteWithTheHashOfWhatWasWrittenAndDeletesWithADash() throws Exception {
        BaobabWorkspaceLocator locator = mock(BaobabWorkspaceLocator.class);
        when(locator.workspaceRoot()).thenReturn(workspace);
        WorkspaceSourceWrites writes = new WorkspaceSourceWrites(locator);

        Path layout = Files.createDirectories(workspace.resolve("app/src/main/resources")).resolve("Expense.document.json");
        Files.writeString(layout, "{}");
        writes.record(layout);
        Files.delete(layout);
        writes.record(layout);

        List<String> lines = Files.readAllLines(workspace.resolve(WorkspaceSourceWrites.LOG_PATH));
        // sha-256 of "{}"
        assertThat(lines).containsExactly(
                "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a\t" + layout.toAbsolutePath(),
                "-\t" + layout.toAbsolutePath());
    }
}
