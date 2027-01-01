package com.baobab.server.persistence;

import com.baobab.core.Baobab;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.job.JobWorker;
import com.baobab.core.notification.Recipient;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.notification.NotificationService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Every framework page, queue and worker limit at 1 or 2, with a handful of records: each read crosses page
 * boundaries, lands on an exact multiple, meets a full queue and resumes. Nothing is refused or cut, and every count
 * comes out exact. Large numbers hide paging bugs; small limits show them.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.pages.size=2",
        "baobab.notifications.inline-recipients=2",
        "baobab.notifications.queue-capacity=2",
        "baobab.notifications.workers=1",
        "baobab.notifications.sweep-interval-ms=200",
        "baobab.jobs.initial-delay=3600000"})
@AutoConfigureMockMvc
@Import(TightLimitsIntegrationTest.Config.class)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TightLimitsIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";
    private static final int CLERKS = 7;

    @Autowired private MockMvc mvc;
    @Autowired private NotificationService notifications;
    @Autowired private JobWorker worker;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Pages pages;

    private String clerks;
    private String clerksId;
    private String outsider;

    @TestConfiguration
    static class Config {
        @Bean("tightPages")
        Pages tightPages() {
            return new Pages();
        }
    }

    /** Records each page a batch hands over: its size, whether it was the last, and the fields it carried. */
    public static class Pages {
        final List<Integer> sizes = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> last = Collections.synchronizedList(new ArrayList<>());
        final List<Map<String, Object>> rows = Collections.synchronizedList(new ArrayList<>());

        public BatchOutcome take(BatchPage page) {
            sizes.add(page.items().size());
            last.add(page.last());
            rows.addAll(page.rows());
            return BatchOutcome.done(page.items().size());
        }
    }

    @BeforeAll
    void people() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        clerks = "Clerks " + suffix;
        clerksId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + clerks + "\"}")).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        for (int i = 0; i < CLERKS; i++) user("clerk" + i + "-" + suffix, clerksId);
        outsider = user("outsider-" + suffix, null);
    }

    @Test
    void theFrameworkPageSizeIsTheOneConfigured() {
        assertThat(BaobabPages.defaultSize()).isEqualTo(2);
    }

    @Test
    void aRoleAndNamedPeopleAreEachReachedOnceThroughPagesOfTwoAndAQueueOfTwo() throws Exception {
        String subject = "Tight " + UUID.randomUUID();
        String clerk = firstClerk();
        // Seven in the role, one of them also named, and one named person outside it: eight people, past the inline two.
        String name = system(() -> notifications.send(Baobab.notify("tight.check")
                .to(Recipient.role(clerks), Recipient.user(clerk), Recipient.user(outsider))
                .channels("system").subject(subject).request()));
        runJobs();
        awaitInbox(subject, CLERKS + 1);
        assertThat(inbox(subject)).isEqualTo(CLERKS + 1);
        long deadline = System.currentTimeMillis() + 15_000;
        while (!"Sent".equals(stateOf(name)) && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(stateOf(name)).isEqualTo("Sent");
        assertThat(system(() -> notifications.outcome(name)).total()).isEqualTo(CLERKS + 1);
    }

    @Test
    void theQueryBuilderReadsEveryRowInPagesAndALimitIsFittedNotRefused() {
        List<Integer> sizes = new ArrayList<>();
        long read = system(() -> Baobab.query("User").select("email").where("primary_role", "=", UUID.fromString(clerksId))
                .each(0, rows -> sizes.add(rows.size())));
        assertThat(read).isEqualTo(CLERKS);
        assertThat(sizes).containsExactly(2, 2, 2, 1);

        // Cursor pages: each picks up after the last id, and the last says there is no more.
        List<String> seen = new ArrayList<>();
        String after = null;
        while (true) {
            String cursor = after;
            BaobabQuery.QueryPage page = system(() -> Baobab.query("User").select("email")
                    .where("primary_role", "=", UUID.fromString(clerksId)).pageAfter(cursor, 3));
            page.rows().forEach(row -> seen.add(String.valueOf(row.get("email"))));
            if (!page.more()) break;
            after = page.next();
        }
        assertThat(seen).hasSize(CLERKS).doesNotHaveDuplicates();

        // A limit past the largest page is read as the largest page.
        assertThat(system(() -> Baobab.query("User").select("email").limit(50_000).rows())).isNotEmpty();
    }

    @Test
    void aBatchWithSelectReadsNarrowRowsInPagesOfTheConfiguredSize() {
        pages.sizes.clear();
        pages.last.clear();
        pages.rows.clear();
        system(() -> Baobab.batches().over("User", List.of(new FilterCriterion("primary_role", SqlFilterOperator.EQ, UUID.fromString(clerksId))))
                .select("email").asSystem().run("tightPages", "take", Map.of()));
        runJobs();
        assertThat(pages.sizes).containsExactly(2, 2, 2, 1);
        assertThat(pages.last).containsExactly(false, false, false, true);
        assertThat(pages.rows).hasSize(CLERKS).allSatisfy(row -> assertThat(row.keySet()).containsExactlyInAnyOrder("email", "id"));
    }

    @Test
    void markAllReadReachesEveryUnreadItemPastAPage() throws Exception {
        for (int i = 0; i < 5; i++) {
            String subject = "Unread " + i + " " + UUID.randomUUID();
            system(() -> notifications.sendNow(Baobab.notify("tight.check").to(Recipient.user(ADMIN)).channels("system").subject(subject).request()));
        }
        as(post("/api/notifications/inbox/read-all")).andExpect(status().isOk());
        String inbox = as(get("/api/notifications/inbox?unread=true")).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Integer>read(inbox, "$.unread")).isZero();
    }

    private String firstClerk() {
        return jdbc.queryForObject("SELECT email FROM tabUser WHERE primary_role = ? ORDER BY email LIMIT 1", String.class, UUID.fromString(clerksId));
    }

    private void runJobs() {
        for (int i = 0; i < 100 && worker.runNext(); i++) {
            // Each page of a batch is one run of its job.
        }
    }

    private void awaitInbox(String subject, long count) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (inbox(subject) < count && System.currentTimeMillis() < deadline) Thread.sleep(100);
        Thread.sleep(300);
    }

    private long inbox(String subject) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tabUserNotification WHERE title = ?", Long.class, subject);
    }

    private String stateOf(String name) {
        return jdbc.queryForObject("SELECT status FROM tabNotification WHERE name = ?", String.class, name);
    }

    private String user(String name, String roleId) throws Exception {
        String email = name + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(roleId == null
                ? "{\"email\": \"%s\", \"first_name\": \"%s\", \"last_name\": \"Tester\"}".formatted(email, name)
                : "{\"email\": \"%s\", \"first_name\": \"%s\", \"last_name\": \"Tester\", \"primary_role\": \"%s\"}".formatted(email, name, roleId)))
                .andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }
}
