package com.baobab.server.imports;

import com.baobab.core.importing.ImportStore;
import com.baobab.core.job.JobWorker;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.progress.ProgressState;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes=BaobabServerApplication.class,properties={"baobab.jobs.initial-delay=3600000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ImportIntegrationTest.Policies.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class ImportIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JobWorker backgroundWorker;
    final WorkerDrain worker = new WorkerDrain();
    class WorkerDrain { void poll() { for (int i=0; i<100 && backgroundWorker.runNext(); i++) { } } }
    @Autowired ImportService imports;
    @Autowired ImportStore store;
    @Autowired BaobabProgressTracker progress;
    @Autowired BaobabListQueryPlanner dialect;
    static final String ACTOR="developer@baobab.local",TENANT="tenant-alpha";

    static volatile boolean restrictTask, protectDescription, restrictProject;
    @TestConfiguration
    static class Policies {
        @Bean
        BaobabRecordScope importScope() {
            return type -> (restrictTask && type.equals("Task")) || (restrictProject && type.equals("Project"))
                ? List.of(new FilterCriterion(type.equals("Task")?"subject":"project_name",SqlFilterOperator.LIKE,"Visible%")) : List.of();
        }
        @Bean
        BaobabFieldPolicy importPolicy() {
            return new BaobabFieldPolicy() {
                public Set<String> protectedFields(String type) {return protectDescription && type.equals("Task")?Set.of("description"):Set.of();}
            };
        }
    }
    @Test void scopedCreatesRollBackAndHiddenLinksCannotBeImported() throws Exception {
        String id=upload("Task","Insert","subject\nInvisible row\n");worker.poll();check(id);worker.poll();start(id);
        restrictTask=true;
        try {
            worker.poll();assertThat(run(id).path("state").asString("")).isEqualTo("Failed");
            assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM "+dialect.sqlDialect().tableName("tabTask")+" WHERE subject='Invisible row' AND tenant_id=?",Integer.class,TENANT)).isZero();
        } finally {restrictTask=false;}
        String project="Hidden-"+UUID.randomUUID();create("Project","{\"project_name\":\""+project+"\",\"start_date\":\"2026-12-06\"}");
        String linked=upload("Task","Insert","subject,project\nLinked,"+project+"\n");worker.poll();
        restrictProject=true;
        try {check(linked);worker.poll();assertThat(run(linked).path("state").asString("")).isEqualTo("Draft");assertThat(rows(linked).get(0).path("error_message").asString("")).contains("not found or is not accessible");}
        finally {restrictProject=false;}
    }
    @Test void newFieldProtectionStopsPreviouslyCheckedWrites() throws Exception {
        String id=upload("Task","Insert","subject,description\nProtected import,confidential\n");worker.poll();check(id);worker.poll();start(id);
        protectDescription=true;
        try {worker.poll();assertThat(run(id).path("state").asString("")).isEqualTo("Failed");assertThat(rows(id).get(0).path("state").asString("")).isEqualTo("Planned");}
        finally {protectDescription=false;}
    }
    @Test void csvProjectAndExcelTaskRunInBackgroundWithLinks() throws Exception {
        String project="Import-"+UUID.randomUUID();
        String projectRun=upload("Project","Insert","project_name,start_date,status\n"+project+",2026-12-06,Planning\n");
        assertThat(run(projectRun).path("state").asString("")).isEqualTo("Uploaded");
        worker.poll();check(projectRun);worker.poll();
        assertThat(run(projectRun).path("state").asString("")).isEqualTo("Ready");
        assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM "+dialect.sqlDialect().tableName("tabProject")+" WHERE name=? AND tenant_id=?",Integer.class,project,TENANT)).isZero();
        start(projectRun);worker.poll();
        assertThat(run(projectRun).path("state").asString("")).isEqualTo("Completed");
        // The job told the importer how far it got, live, and the last word is that it finished.
        var shown = TenantContext.callAs(TenantContext.system(TENANT),
                () -> progress.of("import:" + projectRun).read()).orElseThrow();
        assertThat(shown.state()).isEqualTo(ProgressState.State.DONE);
        assertThat(shown.message()).isEqualTo("Project import finished");
        assertThat(shown.owner()).isEqualTo(ACTOR);
        JsonNode saved=getRecord("Project",project);
        assertThat(saved.path("created_by").asString("")).isEqualTo(ACTOR);
        byte[] xlsx=workbook(List.of(List.of("subject","project","due_date"),List.of("Imported task",project,"2026-12-20")));
        String taskRun=upload("Task","Insert","tasks.xlsx",xlsx);
        worker.poll();check(taskRun);worker.poll();start(taskRun);
        start(taskRun);worker.poll();
        JsonNode row=rows(taskRun).get(0);
        assertThat(row.path("state").asString("")).isEqualTo("Success");
        assertThat(row.path("result_name").asString("")).startsWith("TSK-");
        JsonNode task=getRecord("Task",row.path("result_name").asString(""));
        assertThat(task.path("project").asString("")).isEqualTo(saved.path("id").asString(""));
        assertThat(task.path("status").asString("")).isEqualTo("Open");
    }
    @Test void taskUpdatesPreserveChildrenAndBlankValuesUnlessExplicitlyCleared() throws Exception {
        JsonNode task=create("Task","{\"subject\":\"Preserve children\",\"description\":\"keep me\",\"sub_task_items\":[{\"title\":\"Keep this child\",\"status\":\"Todo\"}]}");
        String name=task.path("name").asString("");JsonNode children=task.get("sub_task_items");
        String id=upload("Task","Update","name,subject,description\n"+name+",Changed subject,\n");
        worker.poll();check(id);worker.poll();start(id);worker.poll();
        JsonNode updated=getRecord("Task",name);
        assertThat(updated.path("subject").asString("")).isEqualTo("Changed subject");
        assertThat(updated.path("description").asString("")).isEqualTo("keep me");
        assertThat(updated.path("sub_task_items").get(0).path("id")).isEqualTo(children.get(0).path("id"));
        assertThat(updated.path("sub_task_items").get(0).path("title").asString("")).isEqualTo("Keep this child");
        String clear=upload("Task","Update","name,description\n"+name+",\n");
        worker.poll();check(clear,Set.of("description"));worker.poll();start(clear);worker.poll();
        assertThat(getRecord("Task",name).path("description").asString("")).isEmpty();
    }
    @Test void missingRequiredInputAndInvalidDatesCannotStart() throws Exception {
        String id=upload("Project","Insert","project_name,start_date\nMissing date,not-a-date\n");
        worker.poll();check(id);worker.poll();
        assertThat(run(id).path("state").asString("")).isEqualTo("Draft");
        assertThat(rows(id).get(0).path("error_message").asString("")).contains("Start Date");
        mvc.perform(auth(post("/api/imports/{id}/start",id))).andExpect(status().isBadRequest());
    }
    @Test void childMappingsAndDuplicateTargetsAreRejected() throws Exception {
        var task=create("Task","{\"subject\":\"Duplicate target\"}");String name=task.path("name").asString("");
        String id=upload("Task","Update","name,subject\n"+name+",First\n"+task.path("id").asString("")+",Second\n");
        worker.poll();check(id);worker.poll();
        assertThat(run(id).path("state").asString("")).isEqualTo("Draft");
        assertThat(rows(id).get(1).path("error_message").asString("")).contains("Repeated");
        String children=upload("Task","Insert","subject,sub_task_items\nMain,[]\n");worker.poll();
        mvc.perform(auth(post("/api/imports/{id}/check",children)).contentType("application/json").content("{\"mapping\":{\"subject\":\"subject\",\"sub_task_items\":\"sub_task_items\"}}")).andExpect(status().isBadRequest());
        String template=mvc.perform(auth(get("/api/imports/template").param("document","Task"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(template).doesNotContain("sub_task_items","tenant_id");
    }
    @Test void staleUpdateConflictsAndOtherRowsContinue() throws Exception {
        var first=create("Task","{\"subject\":\"First\"}");var second=create("Task","{\"subject\":\"Second\"}");
        String id=upload("Task","Update","name,subject\n"+first.path("name").asString("")+",Imported first\n"+second.path("name").asString("")+",Imported second\n");
        worker.poll();check(id);worker.poll();
        mvc.perform(auth(put("/api/document/Task/{name}",first.path("name").asString(""))).contentType("application/json").content("{\"subject\":\"Edited after preview\"}")).andExpect(status().isOk());
        start(id);worker.poll();
        assertThat(run(id).path("state").asString("")).isEqualTo("CompletedWithErrors");
        assertThat(getRecord("Task",first.path("name").asString("")).path("subject").asString("")).isEqualTo("Edited after preview");
        assertThat(getRecord("Task",second.path("name").asString("")).path("subject").asString("")).isEqualTo("Imported second");
    }
    @Test void cancellationResumeAndConcurrentWorkersNeverReplaySuccess() throws Exception {
        String id=upload("Task","Insert","subject\nOne\nTwo\nThree\n");worker.poll();check(id);worker.poll();start(id);
        assertThat(imports.advance(id)).isTrue();
        mvc.perform(auth(post("/api/imports/{id}/cancel",id))).andExpect(status().isOk());
        worker.poll();assertThat(rows(id).findValuesAsString("state")).containsExactly("Success","Planned","Planned");
        mvc.perform(auth(post("/api/imports/{id}/resume",id))).andExpect(status().isAccepted());
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {var a=pool.submit(()->{for(int i=0;i<5;i++)imports.advance(id);});var b=pool.submit(()->{for(int i=0;i<5;i++)imports.advance(id);});a.get(30,TimeUnit.SECONDS);b.get(30,TimeUnit.SECONDS);}finally{pool.shutdownNow();}
        assertThat(rows(id).findValuesAsString("state")).containsExactly("Success","Success","Success");
        var names=rows(id).findValuesAsString("result_name");assertThat(new HashSet<>(names)).hasSize(3);
        assertThat(run(id).path("state").asString("")).isEqualTo("Completed");
    }
    @Test void importsAndArtifactsArePrivateToSubmitterAndTenant() throws Exception {
        String id=upload("Task","Insert","subject\nPrivate import\n");
        mvc.perform(get("/api/imports/{id}",id).header("X-Baobab-Actor",ACTOR).header("X-Baobab-Tenant","default")).andExpect(status().isNotFound());
        mvc.perform(get("/api/imports/{id}/rows",id).header("X-Baobab-Actor","admin@baobab.local").header("X-Baobab-Tenant",TENANT)).andExpect(status().isNotFound());
        String source=String.valueOf(store.run(id).get("file_id"));
        mvc.perform(get("/api/core/files/{id}/content",source).header("X-Baobab-Actor","admin@baobab.local").header("X-Baobab-Tenant",TENANT)).andExpect(status().isNotFound());
        mvc.perform(auth(get("/api/imports/fields").param("document","SubTaskItem"))).andExpect(status().isBadRequest());
        mvc.perform(auth(get("/api/imports/fields").param("document","User"))).andExpect(status().isBadRequest());
    }
    @Test void disablingSubmitterAfterCheckStopsExecution() throws Exception {
        String id=upload("Task","Insert","subject\nDo not import\n");worker.poll();check(id);worker.poll();start(id);
        store.jdbc.update("UPDATE "+dialect.sqlDialect().tableName("tabUser")+" SET enabled=false WHERE email=? AND tenant_id=?",ACTOR,TENANT);
        try {worker.poll();assertThat(store.run(id).get("state")).isEqualTo("Failed");assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND state='Success'",Integer.class,id)).isZero();}
        finally {store.jdbc.update("UPDATE "+dialect.sqlDialect().tableName("tabUser")+" SET enabled=true WHERE email=? AND tenant_id=?",ACTOR,TENANT);}
    }
    @Test void templatesContainThreeRowsAndPreviewStartsAtFirstRecords() throws Exception {
        for (String type : List.of("Project","Task")) {
            String template=mvc.perform(auth(get("/api/imports/template").param("document",type))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var parsed=new ImportFileReader().read(new ByteArrayInputStream(template.getBytes(StandardCharsets.UTF_8)),"template.csv",null,",");
            assertThat(parsed.rows()).hasSize(3);
            assertThat(parsed.headers()).doesNotContain("tenant_id","sub_task_items");
        }
        String id=upload("Task","Insert","subject\nFirst\nSecond\nThird\nFourth\n");worker.poll();
        JsonNode preview=mapper.readTree(mvc.perform(auth(get("/api/imports/{id}/rows",id).param("limit","3"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(preview).hasSize(3);assertThat(preview.get(0).path("cells").get(0).asString("")).isEqualTo("First");
        assertThat(run(id).path("job_name").asString("")).startsWith("JOB-");
    }
    @Test void failedFilesHaveDownloadableFileLevelErrors() throws Exception {
        String id=upload("Task","Insert","subject,subject\nOne,Two\n");worker.poll();
        assertThat(run(id).path("state").asString("")).isEqualTo("Failed");
        String report=mvc.perform(auth(get("/api/imports/{id}/errors",id))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(report).contains("Column headers");
    }
    @Test void overLimitFileRollsBackStagedBatches() throws Exception {
        var csv=new StringBuilder("subject\n");for(int i=0;i<5001;i++)csv.append("Large input ").append(i).append('\n');
        String id=upload("Task","Insert",csv.toString());worker.poll();
        assertThat(run(id).path("state").asString("")).isEqualTo("Failed");
        assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=?",Integer.class,id)).isZero();
    }
    private String upload(String type,String mode,String csv) throws Exception {return upload(type,mode,"rows.csv",csv.getBytes(StandardCharsets.UTF_8));}
    private String upload(String type,String mode,String name,byte[] bytes) throws Exception {
        var file=new MockMultipartFile("file",name,"application/octet-stream",bytes);
        String body=mvc.perform(multipart("/api/imports").file(file).param("document",type).param("mode",mode).header("X-Baobab-Tenant",TENANT).header("X-Baobab-Actor",ACTOR)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("id").asString("");
    }
    private void check(String id) throws Exception {check(id,Set.of());}
    private void check(String id,Set<String> clear) throws Exception {
        var run=run(id);var body=mapper.createObjectNode();body.set("mapping",run.get("mapping"));body.set("clear",mapper.valueToTree(clear));
        mvc.perform(auth(post("/api/imports/{id}/check",id)).contentType("application/json").content(body.toString())).andExpect(status().isAccepted());
    }
    private void start(String id) throws Exception {mvc.perform(auth(post("/api/imports/{id}/start",id))).andExpect(status().isAccepted());}
    private JsonNode run(String id) throws Exception {return mapper.readTree(mvc.perform(auth(get("/api/imports/{id}",id))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode rows(String id) throws Exception {return mapper.readTree(mvc.perform(auth(get("/api/imports/{id}/rows",id))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode create(String type,String body) throws Exception {return mapper.readTree(mvc.perform(auth(post("/api/document/{type}",type)).contentType("application/json").content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());}
    private JsonNode getRecord(String type,String name) throws Exception {return mapper.readTree(mvc.perform(auth(get("/api/document/{type}/{name}",type,name))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request) {return request.header("X-Baobab-Tenant",TENANT).header("X-Baobab-Actor",ACTOR);}
    static byte[] workbook(List<List<String>> rows) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)) {
            entry(zip,"xl/workbook.xml","<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Data\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip,"xl/_rels/workbook.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            var sheet=new StringBuilder("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
            for(int i=0;i<rows.size();i++){sheet.append("<row r=\"").append(i+1).append("\">");for(int j=0;j<rows.get(i).size();j++)sheet.append("<c r=\"").append((char)('A'+j)).append(i+1).append("\" t=\"inlineStr\"><is><t>").append(rows.get(i).get(j).replace("&","&amp;").replace("<","&lt;")).append("</t></is></c>");sheet.append("</row>");}
            entry(zip,"xl/worksheets/sheet1.xml",sheet.append("</sheetData></worksheet>").toString());
        }return bytes.toByteArray();
    }
    private static void entry(ZipOutputStream zip,String name,String text) throws IOException {zip.putNextEntry(new ZipEntry(name));zip.write(text.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
}
