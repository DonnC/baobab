package com.baobab.server.imports;

import com.baobab.core.job.JobQueues;
import com.baobab.core.job.JobWorker;
import com.baobab.server.BaobabServerApplication;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import tools.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Measured workload, not a user-capacity claim. Never runs in ordinary CI. */
@SpringBootTest(classes=BaobabServerApplication.class,properties="baobab.jobs.initial-delay=3600000")
@AutoConfigureMockMvc @ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named="BAOBAB_IMPORT_PERFORMANCE",matches="1")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class ImportPerformanceIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired JobWorker worker; @Autowired DataSource dataSource;
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        if(System.getenv("BAOBAB_IMPORT_TEST_URL")!=null)ImportPostgresIntegrationTest.database(registry);
    }
    @Test void fiveSubmittersImportFiveHundredRowsEachWithBoundedWorkers() throws Exception {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        String role=request("developer@baobab.local",post("/api/document/Role"),Map.of("role_name","Import test "+suffix)).path("id").asString("");
        request("developer@baobab.local",post("/api/document/RolePermission"),Map.of("role",role,"document_type","Task","has_read",true,"has_create",true,"has_write",true));
        var actors=new ArrayList<String>();var runs=new LinkedHashMap<String,String>();
        for(int user=0;user<5;user++) {
            String actor="import-"+suffix+"-"+user+"@example.org";actors.add(actor);
            request("developer@baobab.local",post("/api/document/User"),Map.of("email",actor,"first_name","Import test","primary_role",role));
            var csv=new StringBuilder("subject,description\n");for(int row=0;row<500;row++)csv.append("perf-").append(suffix).append('-').append(user).append('-').append(row).append(',').append("x".repeat(100)).append('\n');
            var file=new MockMultipartFile("file","tasks.csv","text/csv",csv.toString().getBytes(StandardCharsets.UTF_8));
            var response=mvc.perform(multipart("/api/imports").file(file).param("document","Task").header("X-Baobab-Actor",actor).header("X-Baobab-Tenant","default")).andExpect(status().isAccepted()).andReturn().getResponse();
            runs.put(actor,mapper.readTree(response.getContentAsString()).path("id").asString(""));
        }
        worker.executeQueuedJobs();await(runs,"Draft",null);
        for(var entry:runs.entrySet()) {
            JsonNode run=request(entry.getKey(),get("/api/imports/"+entry.getValue()),null);
            request(entry.getKey(),post("/api/imports/"+entry.getValue()+"/check"),Map.of("mapping",mapper.convertValue(run.get("mapping"),Map.class)));
        }
        worker.executeQueuedJobs();await(runs,"Ready",null);
        for(var entry:runs.entrySet())request(entry.getKey(),post("/api/imports/"+entry.getValue()+"/start"),Map.of());
        long started=System.nanoTime(),heapBefore=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        var measure=new Measure();worker.executeQueuedJobs();await(runs,"Completed",measure);
        double seconds=(System.nanoTime()-started)/1_000_000_000.0;
        measure.latency.sort(Double::compareTo);
        var report=new LinkedHashMap<String,Object>();report.put("workload","five users, 500 Task inserts each, in-process HTTP (MockMvc)");
        report.put("database",databaseVersion());report.put("rows",2500);report.put("seconds",seconds);report.put("rows_per_second",2500/seconds);
        report.put("max_active_import_workers",measure.maxWorkers);report.put("import_queue_workers",worker.workers(JobQueues.NORMAL));report.put("max_active_workers_all_queues",measure.maxAllWorkers);report.put("heap_before_bytes",heapBefore);report.put("sampled_peak_heap_bytes",measure.peakHeap);
        report.put("status_p95_ms",measure.latency.get(Math.min(measure.latency.size()-1,(int)(measure.latency.size()*.95))));report.put("scope","Local workload measurement; excludes real network/browser concurrency; sampled heap is not retained-heap analysis");
        Path path=Path.of(System.getProperty("baobab.import.performance.report","target/import-performance.json"));Files.createDirectories(path.toAbsolutePath().getParent());mapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(),report);
        // Imports run on the normal queue: its busy workers never pass its own count, and all queues never pass the server's.
        assertThat(measure.maxWorkers).isBetween(1,worker.workers(JobQueues.NORMAL));
        assertThat(measure.maxAllWorkers).isLessThanOrEqualTo(worker.workerLimit());
    }
    static class Measure {final List<Double> latency=new ArrayList<>();int maxWorkers;int maxAllWorkers;long peakHeap;}
    private String databaseVersion() throws Exception {
        try(var connection=dataSource.getConnection()){var meta=connection.getMetaData();return meta.getDatabaseProductName()+" "+meta.getDatabaseProductVersion();}
    }
    private void await(Map<String,String> runs,String expected,Measure measure) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(System.nanoTime()<end) {
            boolean done=true;
            for(var entry:runs.entrySet()) {
                long start=System.nanoTime();JsonNode run=request(entry.getKey(),get("/api/imports/"+entry.getValue()),null);
                if(measure!=null)measure.latency.add((System.nanoTime()-start)/1_000_000.0);
                assertThat(run.path("state").asString("")).isNotEqualTo("Failed");done &= run.path("state").asString("").equals(expected);
            }
            if(measure!=null){measure.maxWorkers=Math.max(measure.maxWorkers,worker.activeWorkers(JobQueues.NORMAL));measure.maxAllWorkers=Math.max(measure.maxAllWorkers,worker.activeWorkers());measure.peakHeap=Math.max(measure.peakHeap,ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());}
            if(done)return;Thread.sleep(25);
        }throw new AssertionError("Imports did not reach "+expected+" within 120 seconds");
    }
    private JsonNode request(String actor,MockHttpServletRequestBuilder request,Object body) throws Exception {
        request.header("X-Baobab-Actor",actor).header("X-Baobab-Tenant","default");
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsString(body));
        var result=mvc.perform(request).andExpect(status().is2xxSuccessful()).andReturn().getResponse();return mapper.readTree(result.getContentAsString());
    }
}
