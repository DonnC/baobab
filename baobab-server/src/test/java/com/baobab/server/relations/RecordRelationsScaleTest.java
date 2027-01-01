package com.baobab.server.relations;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * How relation checks and lists behave with many records, shares and people. Run on demand:
 * {@code ./mvnw test -pl baobab-server -Dtest=RecordRelationsScaleTest -Dbaobab.measure=true}.
 */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "baobab.measure", matches = "true")
class RecordRelationsScaleTest {
    private boolean postgres;
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final int PROJECTS = 10_000, SHARES = 50_000, CHECKS = 500;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired BaobabDB db;

    @Test
    void measure() throws Exception {
        postgres = jdbc.execute((Connection connection) -> connection.getMetaData().getDatabaseProductName()).toLowerCase().contains("postgres");
        System.out.println("MEASURE database " + (postgres ? "PostgreSQL" : "H2"));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Scale " + suffix + "\"}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.id");
        String holder = "holder-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + holder
                + "\", \"first_name\": \"Holder\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());
        String seed = JsonPath.read(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                .content("{\"project_name\": \"Seed " + suffix + "\", \"status\": \"Draft\"}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.name");
        BaobabDocument seedRecord = system(() -> Baobab.get("Project", seed).orElseThrow());
        system(() -> Baobab.sharing().share(seedRecord, RecordGrant.user(holder).as("activator")));

        long started = System.nanoTime();
        String projects = db.table("Project"), shares = db.table("RecordShare");
        clone(projects, "id = '" + seedRecord.getId() + "'", PROJECTS, "x");
        // Five relations or shares on every cloned project, held by 1,000 other people; the holder gets 20 of them.
        String shareSeed = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM " + shares + " WHERE ref_id = ?", String.class, seedRecord.getId().toString());
        String holderId = jdbc.queryForObject("SELECT recipient_id FROM " + shares + " WHERE id = CAST(? AS UUID)", String.class, shareSeed);
        String holderProjects = String.join(", ", IntStream.rangeClosed(1, 20).mapToObj(i -> "'" + seed + "-x" + i + "'").toList());
        List<String> columns = columns(shares);
        String select = String.join(", ", columns.stream().map(column -> switch (column.toLowerCase()) {
            case "id" -> uuid();
            case "name" -> "CONCAT(p.name, '-s', r.x)";
            case "ref_id" -> "CAST(p.id AS VARCHAR)";
            case "ref_name" -> "p.name";
            case "recipient_id" -> "CASE WHEN r.x = 1 AND p.name IN (" + holderProjects + ") THEN '" + holderId
                    + "' ELSE CONCAT('someone-', MOD(r.x * 211 + LENGTH(p.name) * 7, 50), RIGHT(p.name, 2)) END";
            default -> "t." + column;
        }).toList());
        jdbc.update("INSERT INTO " + shares + " (" + String.join(", ", columns) + ") SELECT " + select + " FROM " + shares + " t CROSS JOIN "
                + projects + " p CROSS JOIN " + range(SHARES / PROJECTS) + " WHERE t.id = CAST(? AS UUID) AND p.name LIKE ?", shareSeed, seed + "-x%");
        System.out.printf("MEASURE seeded %d projects and %d shares in %d ms%n", PROJECTS, SHARES, (System.nanoTime() - started) / 1_000_000);

        BaobabDocument mine = system(() -> Baobab.get("Project", seed + "-x7").orElseThrow());
        BaobabDocument other = system(() -> Baobab.get("Project", seed + "-x5000").orElseThrow());

        assertThat(as(holder, () -> Baobab.can(mine, "activate"))).isTrue();
        assertThat(as(holder, () -> Baobab.can(other, "activate"))).isFalse();
        int statements = statements(() -> as(holder, () -> Baobab.can(mine, "activate")));
        int noRelationStatements = statements(() -> as(holder, () -> Baobab.can(mine, "READ")));
        if (postgres) {
            String plan = "SELECT * FROM " + projects + " WHERE tenant_id = 'default' AND id IN (SELECT CAST(ref_id AS UUID) FROM " + shares
                    + " WHERE tenant_id = 'default' AND recipient_id IN ('" + holderId + "', 'x') AND (expires_at IS NULL OR expires_at > now()) AND ref_type = 'Project') AND id = '" + mine.getId() + "'";
            jdbc.execute("ANALYZE");
            jdbc.queryForList("EXPLAIN ANALYZE " + plan).forEach(row -> System.out.println("MEASURE pgplan " + row.values().iterator().next()));
        }
        System.out.printf("MEASURE one relation check: %d SQL statement(s); a READ check on the same record: %d%n", statements, noRelationStatements);

        for (int i = 0; i < 100; i++) as(holder, () -> Baobab.can(mine, "activate"));

        long readStart = System.nanoTime();
        for (int i = 0; i < CHECKS; i++) as(holder, () -> Baobab.can(mine, "READ"));
        System.out.printf("MEASURE READ check on the same record (no relation work): %.3f ms on average%n", (System.nanoTime() - readStart) / 1e6 / CHECKS);
        long missStart = System.nanoTime();
        for (int i = 0; i < CHECKS; i++) as(holder, () -> Baobab.can(other, "activate"));
        System.out.printf("MEASURE relation check on a record they have no part in: %.3f ms on average%n", (System.nanoTime() - missStart) / 1e6 / CHECKS);
        long hitStart = System.nanoTime();
        for (int i = 0; i < CHECKS; i++) as(holder, () -> Baobab.can(mine, "activate"));
        System.out.printf("MEASURE relation check on their record: %.3f ms on average%n", (System.nanoTime() - hitStart) / 1e6 / CHECKS);
        long listStart = System.nanoTime();
        for (int i = 0; i < 20; i++)
            as(get("/api/document/Project").param("limit", "20"), holder).andExpect(status().isOk()).andExpect(header().string("X-Total-Count", "21"));
        System.out.printf("MEASURE list of the holder's 21 projects among %d: %.1f ms on average%n", PROJECTS + 1, (System.nanoTime() - listStart) / 1e6 / 20);
    }

    /** Copies one row {@code count} times with new ids and names, inside the database. */
    private void clone(String table, String where, int count, String tag) {
        List<String> columns = columns(table);
        String select = String.join(", ", columns.stream().map(column -> switch (column.toLowerCase()) {
            case "id" -> uuid();
            case "name" -> "CONCAT(t.name, '-" + tag + "', r.x)";
            default -> "t." + column;
        }).toList());
        jdbc.update("INSERT INTO " + table + " (" + String.join(", ", columns) + ") SELECT " + select + " FROM " + table
                + " t CROSS JOIN " + range(count) + " WHERE t." + where);
    }

    private String uuid() {
        return postgres ? "gen_random_uuid()" : "RANDOM_UUID()";
    }

    private String range(int count) {
        return postgres ? "generate_series(1, " + count + ") AS r(x)" : "SYSTEM_RANGE(1, " + count + ") r";
    }

    private List<String> columns(String table) {
        return jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE LOWER(table_name) = LOWER(?) ORDER BY ordinal_position",
                String.class, table.replace("\"", ""));
    }

    private static int statements(Runnable work) {
        Logger logger = (Logger) LoggerFactory.getLogger("org.springframework.jdbc.core.JdbcTemplate");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            work.run();
        } finally {
            logger.setLevel(before);
            logger.detachAppender(appender);
        }
        return (int) appender.list.stream().filter(event -> event.getFormattedMessage().startsWith("Executing prepared SQL statement")
                || event.getFormattedMessage().startsWith("Executing SQL query")).count();
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), () -> Baobab.asSystem(work::get));
    }

    private static <T> T as(String user, Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution("default", user, Set.of(), false), work::get);
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
