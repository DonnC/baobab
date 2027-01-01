package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.api.BaobabDocumentPayloadNormalizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** App data loads through the normal save path: each keyed record once, whole or not at all. */
@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppDataLoaderIntegrationTest {

    private static final Clock TODAY = Clock.fixed(Instant.parse("2026-12-04T09:00:00Z"), ZoneOffset.UTC);

    @Autowired private DocumentService<BaobabDocument> documents;
    @Autowired private BaobabDocumentPayloadNormalizer normalizer;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void sampleRecordsLoadWithTheirLinksAndChangesOnceOnly() throws Exception {
        String project = unique("Sample launch");
        String appId = unique("sample");
        String file = """
                {
                  "records": [
                    { "key": "launch", "document": "Project",
                      "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": -7 } } },
                    { "key": "plan", "document": "Task",
                      "values": { "subject": "Draft the %s plan", "status": "Open", "priority": "High",
                                  "project": { "$ref": "launch" }, "due_date": { "$days": 3 } } }
                  ],
                  "changes": [ { "record": "launch", "values": { "status": "Active", "task": { "$ref": "plan" } } } ]
                }""".formatted(project, project);
        AppDataLoader loader = loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId,
                files(), files("10-work.json", file), true));

        loader.run(null);
        loader.run(null);

        List<BaobabDocument> projects = projects(project);
        assertThat(projects).hasSize(1);
        Map<String, Object> saved = asAdmin(() -> documents.toDocumentMap("Project", projects.get(0)));
        assertThat(saved).containsEntry("status", "Active");
        assertThat(String.valueOf(saved.get("start_date"))).startsWith("2026-11-27");

        List<BaobabDocument> tasks = asAdmin(() -> documents.getList("Task",
                List.of(new FilterCriterion("subject", SqlFilterOperator.EQ, "Draft the " + project + " plan")), 5, 0));
        assertThat(tasks).hasSize(1);
        Map<String, Object> task = asAdmin(() -> documents.toDocumentMap("Task", tasks.get(0)));
        assertThat(String.valueOf(task.get("name"))).startsWith("TSK-");
        assertThat(String.valueOf(task.get("project"))).isEqualTo(String.valueOf(saved.get("id")));
        assertThat(String.valueOf(saved.get("task"))).isEqualTo(String.valueOf(task.get("id")));
        assertThat(event(AppDataLoader.Kind.SAMPLE, appId)).isTrue();
    }

    @Test
    void sampleRecordsWaitUntilSomeoneAsksForThem() throws Exception {
        String project = unique("Unrequested");
        String appId = unique("quiet");
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files(), files("10.json", """
                { "records": [ { "document": "Project", "values": { "project_name": "%s", "status": "Planning",
                  "start_date": { "$days": 0 } } } ] }""".formatted(project)), false)).run(null);

        assertThat(projects(project)).isEmpty();
    }

    @Test
    void aLaterVersionAddsOnlyItsNewSampleRecords() throws Exception {
        String first = unique("Sample one");
        String second = unique("Sample two");
        String appId = unique("sample-upgrade");
        String record = """
                { "key": "%s", "document": "Project", "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 } } }""";
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files(),
                files("10.json", "{ \"records\": [ " + record.formatted("one", first) + " ] }"), true)).run(null);
        // Someone deletes the first sample record; the next version adds a second one, and the first stays deleted.
        asAdmin(() -> { documents.delete(projects(first).get(0)); return null; });
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files(), files("10.json",
                "{ \"records\": [ " + record.formatted("one", first) + ", " + record.formatted("two", second) + " ] }"), true)).run(null);

        assertThat(projects(second)).hasSize(1);
        assertThat(projects(first)).isEmpty();
    }

    @Test
    void sampleRecordsReferToSeedRecordsLoadedAtAnEarlierStart() throws Exception {
        String base = unique("Seed base");
        String sample = unique("Sample on seed");
        String appId = unique("sample-on-seed");
        String seed = """
                { "records": [ { "key": "base", "document": "Project",
                  "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 } } } ] }""".formatted(base);
        String samples = """
                { "records": [ { "key": "on-base", "document": "Project",
                  "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 },
                              "description": { "$ref": "base", "field": "name" } } } ] }""".formatted(sample);
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files("10.json", seed), files(), false)).run(null);
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files("10.json", seed), files("10.json", samples), true)).run(null);

        assertThat(projects(sample)).hasSize(1);
        assertThat(projects(sample).get(0).fieldValue("description")).isEqualTo(projects(base).get(0).getName());
        assertThat(projects(base)).hasSize(1);
    }

    @Test
    void seedRecordsLoadEverywhereAndAnUpgradeAddsOnlyNewKeys() throws Exception {
        String first = unique("Seed one");
        String second = unique("Seed two");
        String appId = unique("seed");
        String v1 = """
                { "records": [ { "key": "one", "document": "Project",
                  "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 } } } ] }""".formatted(first);
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files("10.json", v1), files(), false)).run(null);
        assertThat(projects(first)).hasSize(1);

        // People rename the seeded record; the next version of the app adds a second one.
        BaobabDocument seeded = projects(first).get(0);
        asAdmin(() -> {
            documents.hydrateDocument("Project", seeded, Map.of("description", "Edited in Desk"));
            return documents.save(seeded);
        });
        String v2 = """
                { "records": [
                  { "key": "one", "document": "Project",
                    "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 }, "description": "Shipped" } },
                  { "key": "two", "document": "Project",
                    "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 } } } ] }""".formatted(first, second);
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files("10.json", v2), files(), false)).run(null);

        assertThat(projects(second)).hasSize(1);
        assertThat(projects(first)).hasSize(1);
        assertThat(asAdmin(() -> documents.toDocumentMap("Project", projects(first).get(0)))).containsEntry("description", "Edited in Desk");
        assertThat(event(AppDataLoader.Kind.SEED, appId)).isTrue();
    }

    @Test
    void aSetThatFailsPartWayLeavesNothingBehind() throws Exception {
        String project = unique("Half sample");
        String appId = unique("broken");
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files(), files("10.json", """
                { "records": [
                    { "document": "Project", "values": { "project_name": "%s", "status": "Planning", "start_date": { "$days": 0 } } },
                    { "document": "Task", "values": { "subject": "Orphan", "project": { "$ref": "missing" } } }
                ] }""".formatted(project)), true)).run(null);

        assertThat(projects(project)).isEmpty();
        assertThat(event(AppDataLoader.Kind.SAMPLE, appId)).isFalse();
    }

    @Test
    void everySeedRecordNeedsAKey() throws Exception {
        String project = unique("Keyless");
        String appId = unique("keyless");
        loader(new WorkspaceAppResourceLoader.AppData(appId, "baobab-" + appId, files("10.json", """
                { "records": [ { "document": "Project", "values": { "project_name": "%s", "status": "Planning",
                  "start_date": { "$days": 0 } } } ] }""".formatted(project)), files(), false)).run(null);

        assertThat(projects(project)).isEmpty();
    }

    private AppDataLoader loader(WorkspaceAppResourceLoader.AppData data) {
        WorkspaceAppResourceLoader resources = mock(WorkspaceAppResourceLoader.class);
        when(resources.loadAppData()).thenReturn(List.of(data));
        BaobabSecurityBootstrapper defaultOnly = mock(BaobabSecurityBootstrapper.class);
        when(defaultOnly.seededTenants()).thenReturn(List.of("default"));
        return new AppDataLoader(resources, defaultOnly, documents, normalizer,
                new TransactionTemplate(transactionManager), objectMapper, TODAY);
    }

    private TreeMap<String, JsonNode> files(String... nameAndContent) throws Exception {
        TreeMap<String, JsonNode> files = new TreeMap<>();
        for (int i = 0; i < nameAndContent.length; i += 2) {
            files.put(nameAndContent[i], objectMapper.readTree(nameAndContent[i + 1]));
        }
        return files;
    }

    private List<BaobabDocument> projects(String name) {
        return asAdmin(() -> documents.getList("Project",
                List.of(new FilterCriterion("project_name", SqlFilterOperator.EQ, name)), 5, 0));
    }

    private boolean event(AppDataLoader.Kind kind, String appId) {
        return asAdmin(() -> documents.getDocument(BaobabConstants.Resources.INSTALLED_APP_EVENT,
                AppDataLoader.eventKey(kind, appId, "default"))).isPresent();
    }

    private static String unique(String prefix) {
        return prefix + " " + UUID.randomUUID().toString().substring(0, 8);
    }

    private <T> T asAdmin(Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution("default", BaobabSecurityService.ADMIN_EMAIL,
                Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), work);
    }
}
