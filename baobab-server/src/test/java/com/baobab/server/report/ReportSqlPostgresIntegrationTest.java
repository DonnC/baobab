package com.baobab.server.report;

import com.baobab.server.BaobabServerApplication;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SQL reports on PostgreSQL, where the database keeps them to their workspace: a fresh workspace saves and runs its
 * first SQL report, each workspace reads only its own rows, secret columns are refused, Link filters work, and a table
 * is never granted without its row policy. Developer-run (it starts a PostgreSQL container): BAOBAB_POSTGRES_TESTS=1.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.jobs.initial-delay=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "BAOBAB_POSTGRES_TESTS", matches = "1")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReportSqlPostgresIntegrationTest {
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18");
    private static final String ACTOR = "developer@baobab.local";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ReportSqlDatabase reportDatabase;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        DATABASE.start();
        properties.add("baobab.datasource.url", DATABASE::getJdbcUrl);
        properties.add("baobab.datasource.username", DATABASE::getUsername);
        properties.add("baobab.datasource.password", DATABASE::getPassword);
        properties.add("baobab.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @AfterAll
    static void stop() {
        DATABASE.stop();
    }

    @Test
    void sqlReportsAreKeptToTheirWorkspaceByTheDatabase() throws Exception {
        for (String tenant : new String[] {"default", "tenant-alpha"}) {
            // The first SQL report of a fresh workspace saves: its login is made and committed apart from the save.
            String name = report(tenant, "Roles " + tenant, tenant.equals("default") ? "SELECT tenant_id, role_name FROM tabRole" : "SELECT tenant_id, role_name FROM \"tabRole\"", "[]");
            as(tenant, post("/api/reports/" + name + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(Matchers.greaterThan(0)));
        }
        // Even SQL that claims another workspace's id reads only its own rows: the row policy decides, not the wrapper.
        String sneaky = report("tenant-alpha", "Claims default", "SELECT 'tenant-alpha' AS tenant_id, r.tenant_id AS real_workspace FROM tabRole r", "[]");
        as("tenant-alpha", post("/api/reports/" + sneaky + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows[*].real_workspace", everyItem(is("tenant-alpha"))));

        // Secret columns are not granted: a person's extra data holds credential hashes.
        as("default", post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content("""
                {"title": "Secrets", "source": "SQL", "enabled": 1, "sql": "SELECT tenant_id, additional_data FROM tabUser"}
                """)).andExpect(status().is4xxClientError()).andExpect(content("secret"));

        // A Link filter is sent as the record's id.
        String role = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM \"tabRole\" WHERE tenant_id = 'default' LIMIT 1", String.class);
        String byRole = report("default", "Users by role", "SELECT tenant_id, email FROM tabUser WHERE (:role IS NULL OR primary_role = :role)",
                "[{\"fieldname\": \"role\", \"label\": \"Role\", \"fieldtype\": \"Link\", \"options\": \"Role\"}]");
        as("default", post("/api/reports/" + byRole + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"role\": \"" + role + "\"}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(Matchers.lessThan(2)));
        as("default", post("/api/reports/" + byRole + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"role\": \"No such role\"}}"))
                .andExpect(status().isBadRequest()).andExpect(content("picked from its list"));

        // Every granted table has row security and the shared policy, and no secret column is granted.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = current_schema() AND c.relname LIKE 'tab%'
                  AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
                              AND has_column_privilege('baobab_reports', c.oid, a.attnum, 'SELECT'))
                  AND (NOT c.relrowsecurity OR NOT EXISTS (SELECT 1 FROM pg_policies p WHERE p.tablename = c.relname AND p.policyname = 'baobab_report'))
                """, Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT has_column_privilege('baobab_reports', '\"tabUser\"', 'additional_data', 'SELECT')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_roles WHERE rolname LIKE 'baobab_report_%' AND rolname LIKE '%default%'", Long.class)).isZero();

        // A grant of the whole table, as an earlier version left it, is replaced at the next start without any report running.
        jdbc.execute("GRANT SELECT ON \"tabUser\" TO baobab_reports");
        assertThat(jdbc.queryForObject("SELECT has_column_privilege('baobab_reports', '\"tabUser\"', 'additional_data', 'SELECT')", Boolean.class)).isTrue();
        reportDatabase.secureOnStart();
        long until = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < until
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT has_table_privilege('baobab_reports', '\"tabUser\"', 'SELECT')", Boolean.class))) {
            Thread.sleep(200);
        }
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('baobab_reports', '\"tabUser\"', 'SELECT')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_column_privilege('baobab_reports', '\"tabUser\"', 'additional_data', 'SELECT')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_column_privilege('baobab_reports', '\"tabUser\"', 'email', 'SELECT')", Boolean.class)).isTrue();
        // The function that writes to the write-ahead log without limit is taken from everyone (the test login is a superuser).
        assertThat(jdbc.queryForObject("SELECT has_function_privilege('baobab_reports', 'pg_logical_emit_message(boolean,text,text,boolean)', 'EXECUTE')",
                Boolean.class)).isFalse();
    }

    @Test
    void manySavesAtOnceNeverStallTheApp() throws Exception {
        // A workspace's first report makes its login; then the table is taken out of setup, as a new table would be.
        report("default", "Before the burst", "SELECT tenant_id, role_name FROM tabRole", "[]");
        jdbc.execute("REVOKE SELECT ON \"tabRole\" FROM baobab_reports");
        // Twenty saves needing setup at once, while people read lists: one save sets the table up on setup's own
        // connections, the others are told to try again; no save waits on the connections other saves hold.
        var threads = Executors.newVirtualThreadPerTaskExecutor();
        List<Future<Integer>> saves = new ArrayList<>();
        List<Future<Long>> lists = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            int n = i;
            saves.add(threads.submit(() -> as("default", post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content("""
                    {"title": "Burst %d", "source": "SQL", "enabled": 1, "sql": "SELECT tenant_id, role_name FROM tabRole"}
                    """.formatted(n))).andReturn().getResponse().getStatus()));
        }
        for (int i = 0; i < 10; i++) {
            lists.add(threads.submit(() -> {
                long started = System.nanoTime();
                as("default", get("/api/document/Role")).andExpect(status().isOk());
                return (System.nanoTime() - started) / 1_000_000L;
            }));
        }
        List<Integer> statuses = new ArrayList<>();
        for (var save : saves) statuses.add(save.get(60, TimeUnit.SECONDS));
        for (var list : lists) assertThat(list.get(60, TimeUnit.SECONDS)).isLessThan(5_000L);
        threads.shutdown();
        assertThat(statuses).isSubsetOf(201, 409).contains(201);
        // Set up again, so a save afterwards works.
        report("default", "After the burst", "SELECT tenant_id, role_name FROM tabRole", "[]");
        // Each login may hold connections from every server, not one server's share.
        assertThat(jdbc.queryForList("SELECT rolconnlimit FROM pg_roles WHERE rolname LIKE 'baobab\\_report\\_%' AND rolcanlogin", Integer.class))
                .isNotEmpty().containsOnly(10);
    }

    @Test
    void aSaveAnswersQuicklyWhileABackupHoldsEveryTable() throws Exception {
        report("default", "Before the backup", "SELECT tenant_id, role_name FROM tabRole", "[]");
        List<String> tables = jdbc.queryForList("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = current_schema() AND c.relkind = 'r' AND c.relname LIKE 'tab%' AND c.relrowsecurity""", String.class);
        assertThat(tables.size()).isGreaterThan(10);
        // As after an upgrade: every table needs setting up again, which takes a lock a reader blocks.
        for (String table : tables) {
            jdbc.execute("ALTER TABLE \"" + table + "\" DISABLE ROW LEVEL SECURITY");
            jdbc.execute("REVOKE SELECT ON \"" + table + "\" FROM baobab_reports");
        }
        try (var backup = jdbc.getDataSource().getConnection()) {
            backup.setAutoCommit(false);
            try (var sql = backup.createStatement()) {
                // What pg_dump holds for the length of a backup.
                for (String table : tables) sql.execute("LOCK TABLE \"" + table + "\" IN ACCESS SHARE MODE");
            }
            reportDatabase.secureOnStart();
            long started = System.nanoTime();
            int status = as("default", post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content("""
                    {"title": "During the backup", "source": "SQL", "enabled": 1, "sql": "SELECT tenant_id, role_name FROM tabRole"}
                    """)).andReturn().getResponse().getStatus();
            long took = (System.nanoTime() - started) / 1_000_000L;
            assertThat(status).isEqualTo(409);
            assertThat(took).isLessThan(5_000L);
            // Lists of the held tables still answer: setup never queues readers behind it for long.
            long listStarted = System.nanoTime();
            as("default", get("/api/document/Role")).andExpect(status().isOk());
            assertThat((System.nanoTime() - listStarted) / 1_000_000L).isLessThan(2_000L);
            backup.rollback();
        } finally {
            for (String table : tables) jdbc.execute("ALTER TABLE \"" + table + "\" ENABLE ROW LEVEL SECURITY");
        }
    }

    private String report(String tenant, String title, String sql, String filters) throws Exception {
        String body = """
                {"title": %s, "source": "SQL", "enabled": 1, "sql": %s, "filters": %s}
                """.formatted(quote(title), quote(sql), quote(filters));
        var response = as(tenant, post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return new ObjectMapper().readTree(response.getContentAsString()).path("name").asString();
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static ResultMatcher content(String part) {
        return org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(containsString(part));
    }

    private ResultActions as(String tenant, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", tenant).header("X-Baobab-Actor", ACTOR));
    }
}
