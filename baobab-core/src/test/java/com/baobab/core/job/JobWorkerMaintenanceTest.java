package com.baobab.core.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.mockito.Mockito.*;

class JobWorkerMaintenanceTest {
    @TempDir Path root;
    @Test void maintenancePreventsAnyQueuedJobReadOrExecution() throws Exception {
        var service = mock(BackgroundJobService.class);
        var worker = new JobWorker(service, mock(ApplicationContext.class), new ObjectMapper());
        ReflectionTestUtils.setField(worker, "workspaceRoot", root.toString());
        var marker = root.resolve(".baobab/state/upgrade-maintenance.json");
        Files.createDirectories(marker.getParent()); Files.writeString(marker, "pending");
        worker.executeQueuedJobs();
        verifyNoInteractions(service);
        Files.delete(marker);
        when(service.getQueuedJobsPrivileged(JobWorker.JOBS_PER_POLL)).thenReturn(List.of());
        worker.executeQueuedJobs();
        verify(service).getQueuedJobsPrivileged(JobWorker.JOBS_PER_POLL);
    }
    @Test void rehearsalSchedulingFlagSuppressesFrameworkJobs() {
        var service = mock(BackgroundJobService.class);
        var worker = new JobWorker(service, mock(ApplicationContext.class), new ObjectMapper());
        ReflectionTestUtils.setField(worker, "schedulingEnabled", false);
        worker.executeQueuedJobs();
        verifyNoInteractions(service);
    }
}
