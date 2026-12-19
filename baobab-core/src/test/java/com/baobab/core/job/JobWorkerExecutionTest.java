package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.utils.BaobabConstants;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobWorkerExecutionTest {

    public static class ReportJobs {
        int runs;

        @BaobabJob
        public void rebuild(Map<String, Object> args) {
            runs++;
        }

        @BaobabJob
        public void broken() {
            throw new IllegalStateException("ledger is locked");
        }

        public void deleteEverything() {
            runs = -1;
        }
    }

    private BackgroundJob run(ReportJobs bean, String method) {
        BackgroundJobService service = mock(BackgroundJobService.class);
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBean("reportJobs")).thenReturn(bean);
        BackgroundJob job = new BackgroundJob();
        job.setName("JOB-1");
        job.setStatus(BaobabConstants.JOB_STATUS_QUEUED);
        job.setJobClass("reportJobs");
        job.setMethodName(method);
        job.setArgumentsJson(method.equals("rebuild") ? "{\"month\":\"2026-10\"}" : null);
        new JobWorker(context, new com.baobab.core.utils.BaobabJsonUtils(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build()), mock(BackgroundJobQueue.class), 1).processJob(job, false);
        return job;
    }

    @Test
    void shouldNotRunAJobAnotherWorkerClaimed() {
        ReportJobs bean = new ReportJobs();
        BackgroundJobService service = mock(BackgroundJobService.class);
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBean("reportJobs")).thenReturn(bean);
        BackgroundJob job = new BackgroundJob();
        job.setName("JOB-2");
        job.setJobClass("reportJobs");
        job.setMethodName("rebuild");
        var queue = mock(BackgroundJobQueue.class);
        when(queue.next()).thenReturn(null);
        assertThat(new JobWorker(context, new com.baobab.core.utils.BaobabJsonUtils(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build()), queue, 1).runNext()).isFalse();
        assertThat(bean.runs).isZero();
    }

    @Test
    void shouldRunMarkedJobMethods() {
        ReportJobs bean = new ReportJobs();
        BackgroundJob job = run(bean, "rebuild");
        assertThat(job.getStatus()).isEqualTo(BaobabConstants.JOB_STATUS_COMPLETED);
        assertThat(bean.runs).isEqualTo(1);
    }

    @Test
    void shouldRefuseMethodsThatAreNotMarkedAsJobs() {
        ReportJobs bean = new ReportJobs();
        BackgroundJob job = run(bean, "deleteEverything");
        assertThat(job.getStatus()).isEqualTo(BaobabConstants.JOB_STATUS_FAILED);
        assertThat(job.getErrorLog()).contains("@BaobabJob");
        assertThat(bean.runs).isZero();
    }

    @Test
    void shouldRecordTheJobsOwnFailureRatherThanTheReflectionWrapper() {
        BackgroundJob job = run(new ReportJobs(), "broken");
        assertThat(job.getStatus()).isEqualTo(BaobabConstants.JOB_STATUS_FAILED);
        assertThat(job.getErrorLog()).startsWith("com.baobab.core.exception.BaobabJobException:").contains("Caused by: java.lang.IllegalStateException: ledger is locked").doesNotContain("InvocationTargetException");
    }
}
