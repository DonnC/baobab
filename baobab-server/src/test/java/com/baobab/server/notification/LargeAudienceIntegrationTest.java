package com.baobab.server.notification;

import com.baobab.core.Baobab;
import com.baobab.core.batch.BaobabBatchSource;
import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.notification.NotificationOutcome;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import com.baobab.core.job.JobWorker;
import com.jayway.jsonpath.JsonPath;
import java.util.concurrent.atomic.AtomicInteger;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A notification to more people than the inline limit is written by a batch, a page at a time, with pages of five
 * here so the paging is what's tested; the same batch runner serves an app's own work over records.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.notifications.inline-recipients=3",
        "baobab.pages.size=5",
        "baobab.notifications.sweep-interval-ms=300",
        "baobab.jobs.initial-delay=3600000"})
@AutoConfigureMockMvc
@Import(LargeAudienceIntegrationTest.Config.class)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LargeAudienceIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mvc;
    @Autowired private NotificationService notifications;
    @Autowired private JobWorker worker;
    @MockitoSpyBean private JobManager jobs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Pages pages;
    @Autowired private Flaky flaky;
    @Autowired private ApplicationContext context;
    @Autowired private NotificationRecipients recipients;

    private String tellers;
    private String tellersId;
    private String auditors;

    @TestConfiguration
    static class Config {
        @Bean("pageCounter")
        Pages pageCounter() {
            return new Pages();
        }

        @Bean("flakyPages")
        Flaky flakyPages() {
            return new Flaky();
        }

        @Bean("brokenSource")
        Broken brokenSource() {
            return new Broken();
        }

        /** People (not the system) see a Role's description as ****: what a large send must keep hidden too. */
        @Bean
        BaobabFieldPolicy maskedRoleDescriptions() {
            return new BaobabFieldPolicy() {
                @Override public void beforeResponse(String type, Map<String, Object> document) {
                    if ("Role".equals(type) && document.containsKey("description")) document.put("description", "****");
                }
            };
        }
    }

    /** Fails each page's first try, as a deadlock would; counts what each page did once it went through. */
    public static class Flaky {
        final List<Integer> attempts = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> done = Collections.synchronizedList(new ArrayList<>());

        public BatchOutcome count(BatchPage page) {
            attempts.add(page.attempt());
            if (page.attempt() == 1) throw new IllegalStateException("deadlock detected");
            done.add(page.items().size());
            return BatchOutcome.done(page.items().size());
        }
    }

    /** A source whose read always fails, as a database that keeps dropping the connection; records the give-up call. */
    public static class Broken implements BaobabBatchSource {
        final List<String> stopped = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger reads = new AtomicInteger();

        @Override public Slice next(Map<String, Object> arguments, String after, int size) {
            reads.incrementAndGet();
            throw new IllegalStateException("terminating connection due to administrator command");
        }

        public BatchOutcome handle(BatchPage page) {
            return BatchOutcome.done(page.items().size());
        }

        public void gaveUp(Map<String, Object> arguments, String reason) {
            stopped.add(arguments.get("tag") + ": " + reason);
        }
    }

    public static class Pages {
        final List<Integer> sizes = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> last = Collections.synchronizedList(new ArrayList<>());

        public BatchOutcome count(BatchPage page) {
            sizes.add(page.items().size());
            last.add(page.last());
            return BatchOutcome.done(page.items().size());
        }
    }

    @BeforeAll
    void people() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        tellers = "Tellers " + suffix;
        auditors = "Auditors " + suffix;
        tellersId = role(tellers);
        String auditorsId = role(auditors);
        for (int i = 0; i < 12; i++) user("teller" + i + "-" + suffix, tellersId);
        for (int i = 0; i < 4; i++) user("auditor" + i + "-" + suffix, auditorsId);
    }

    @Test
    void aRoleOfTwelveIsWrittenInPagesOfFiveAndSettlesOnce() throws Exception {
        String subject = "Branch closing " + UUID.randomUUID();
        String name = system(() -> notifications.send(Baobab.notify("branch.closing").to(Recipient.role(tellers))
                .channels("system").subject(subject).text("Close by five").request()));
        assertThat(data(name)).contains("\"audience_pending\":true");
        assertThat(inbox(subject)).isZero();

        runJobs();
        long deadline = System.currentTimeMillis() + 15_000;
        while (inbox(subject) < 12 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(inbox(subject)).isEqualTo(12);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tabNotificationDelivery WHERE notification = (SELECT id FROM tabNotification WHERE name = ?)",
                Long.class, name)).isEqualTo(12);
        while (!"Sent".equals(stateOf(name)) && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(stateOf(name)).isEqualTo("Sent");
        assertThat(data(name)).doesNotContain("audience_pending");
    }

    @Test
    void aPersonNamedAndInTheRoleGetsItOnce() throws Exception {
        String subject = "Once " + UUID.randomUUID();
        String teller = jdbc.queryForObject("SELECT email FROM tabUser WHERE primary_role = ? ORDER BY email LIMIT 1", String.class, UUID.fromString(tellersId));
        system(() -> notifications.send(Baobab.notify("branch.closing").to(Recipient.role(tellers), Recipient.user(teller))
                .channels("system").subject(subject).request()));
        runJobs();
        long deadline = System.currentTimeMillis() + 15_000;
        while (inbox(subject) < 12 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        Thread.sleep(300);
        assertThat(inbox(subject)).isEqualTo(12);
    }

    @Test
    void anyAudienceIsSentAndSendNowSaysQueuedWithTheRestWaiting() throws Exception {
        String subject = "Everyone " + UUID.randomUUID();
        NotificationOutcome now = system(() -> notifications.sendNow(Baobab.notify("branch.closing")
                .to(Recipient.role(tellers), Recipient.role(auditors)).channels("system").subject(subject).request()));
        // Sixteen people is past the inline three: nothing is refused; it is queued and says how many are waiting.
        assertThat(now.status()).isEqualTo("Queued");
        assertThat(now.total() + now.waiting()).isEqualTo(16);
        runJobs();
        long deadline = System.currentTimeMillis() + 15_000;
        while (inbox(subject) < 16 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(inbox(subject)).isEqualTo(16);
        assertThat(system(() -> notifications.outcome(now.notification())).waiting()).isZero();
    }

    @Test
    void oneRequestNamesAtMostAThousandRecipientsButARoleReachesAnyNumber() {
        List<Recipient> named = new ArrayList<>();
        for (int i = 0; i <= NotificationService.MAX_NAMED; i++) named.add(Recipient.email("person" + i + "@example.org"));
        assertThatThrownBy(() -> system(() -> notifications.send(Baobab.notify("branch.closing").to(named)
                .channels("system").subject("Too many names").request())))
                .isInstanceOf(BaobabNotificationException.class).hasMessageContaining("names at most 1000").hasMessageContaining("Name a role");
    }

    @Test
    void anAppBatchOverRecordsSeesEveryPageAndTheLastOne() {
        pages.sizes.clear();
        pages.last.clear();
        String job = system(() -> Baobab.batches().over("User", List.of(new FilterCriterion("primary_role", SqlFilterOperator.EQ, UUID.fromString(tellersId))))
                .pageSize(5).asSystem().run("pageCounter", "count", Map.of()));
        runJobs();
        assertThat(pages.sizes).containsExactly(5, 5, 2);
        assertThat(pages.last).containsExactly(false, false, true);
        Object result = system(() -> jobs.result(job).orElseThrow().value());
        assertThat(String.valueOf(result)).contains("12");
    }

    @Test
    void aLargeSendFromAPersonShowsOnlyWhatTheyMaySee() throws Exception {
        String subject = "Masked " + UUID.randomUUID();
        String roleName = "Masked " + UUID.randomUUID().toString().substring(0, 6);
        String roleId = JsonPath.read(mvc.perform(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role_name\": \"" + roleName + "\", \"description\": \"vault code 7731\"}")
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        mvc.perform(post("/api/notifications").contentType(MediaType.APPLICATION_JSON).content("""
                        {"subject": "%s [{{ doc.description }}]", "channels": ["system"],
                         "recipients": [{"kind": "role", "value": "%s"}], "document_type": "Role", "document": "%s"}
                        """.formatted(subject, tellers, roleId))
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isAccepted());
        runJobs();
        long deadline = System.currentTimeMillis() + 15_000;
        while (inbox(subject + " [****]") < 12 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertThat(inbox(subject + " [****]")).isEqualTo(12);
        assertThat(inbox(subject + " [vault code 7731]")).isZero();
    }

    @Test
    void aPageRunAgainWritesNobodyTwice() {
        String subject = "Twice " + UUID.randomUUID();
        String name = system(() -> notifications.send(Baobab.notify("branch.closing").to(Recipient.role(tellers))
                .channels("system").subject(subject).request()));
        NotificationRequest request = Baobab.notify("branch.closing").channels("system").subject(subject).request();
        List<ResolvedRecipient> people = system(() ->
                recipients.members(List.of(UUID.fromString(tellersId)), List.of(), null, 5).people());
        // As after a stop between a page's commit and its checkpoint: the same page twice.
        int first = system(() -> notifications.deliverPage(name, request, people, null));
        int second = system(() -> notifications.deliverPage(name, request, people, null));
        assertThat(first).isEqualTo(5);
        assertThat(second).isZero();
        runJobs();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tabNotificationDelivery WHERE notification = (SELECT id FROM tabNotification WHERE name = ?)",
                Long.class, name)).isEqualTo(12);
    }

    @Test
    void aFailedPageIsTriedAgainAndEachPageIsDoneOnce() {
        flaky.attempts.clear();
        flaky.done.clear();
        system(() -> Baobab.batches().over("User", List.of(new FilterCriterion("primary_role", SqlFilterOperator.EQ, UUID.fromString(tellersId))))
                .pageSize(5).asSystem().run("flakyPages", "count", Map.of()));
        runJobs();
        assertThat(flaky.done).containsExactly(5, 5, 2);
        assertThat(flaky.attempts).containsExactly(1, 2, 1, 2, 1, 2);
    }

    @Test
    void aReadThatAlwaysFailsIsTriedAgainThenTellsTheWhenFailedMethod() {
        Broken broken = brokenBean();
        broken.stopped.clear();
        broken.reads.set(0);
        system(() -> Baobab.batches().from("brokenSource").asSystem().whenFailed("gaveUp")
                .run("brokenSource", "handle", Map.of("tag", "sync")));
        runJobs();
        assertThat(broken.reads.get()).isEqualTo(BatchPage.MAX_ATTEMPTS);
        assertThat(broken.stopped).containsExactly("sync: terminating connection due to administrator command");
    }

    @Test
    void aSendThatFailsSavesNothing() {
        String subject = "Atomic " + UUID.randomUUID();
        Mockito.doThrow(new IllegalStateException("the job table is unavailable")).doCallRealMethod()
                .when(jobs).enqueue(ArgumentMatchers.eq("baobabBatches"), ArgumentMatchers.anyString(),
                        ArgumentMatchers.anyMap(), ArgumentMatchers.any(JobOptions.class));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> system(() -> notifications.send(Baobab.notify("branch.closing")
                        .to(Recipient.role(tellers), Recipient.user(jdbc.queryForObject("SELECT email FROM tabUser WHERE primary_role = ? ORDER BY email LIMIT 1",
                                String.class, UUID.fromString(tellersId)))).channels("system").subject(subject).request())))
                .hasMessageContaining("the job table is unavailable");
        // Neither the notification nor its staged people were kept: nothing waits Queued for ever, and sending again is safe.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tabNotification WHERE subject = ?", Long.class, subject)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + NotificationRecipients.STAGED + " s WHERE NOT EXISTS"
                + " (SELECT 1 FROM tabNotification n WHERE n.name = s.notification)", Long.class)).isZero();
    }

    @Test
    void aLargeNoticeThatStoppedBeforeReachingAnyoneIsFailedNotSent() {
        String subject = "Stopped " + UUID.randomUUID();
        String name = system(() -> notifications.send(Baobab.notify("branch.closing").to(Recipient.role(tellers))
                .channels("system").subject(subject).request()));
        // The batch gives up before writing a page: nobody was reached.
        system(() -> { context.getBean(NotificationAudience.class).stopped(Map.of("notification", name), "the source is gone"); return null; });
        assertThat(jdbc.queryForObject("SELECT status FROM tabNotification WHERE name = ?", String.class, name))
                .isEqualTo(NotificationStatus.FAILED);
    }

    @Test
    void aMistypedNamedPersonIsCountedAsNotReached() {
        String subject = "Typo " + UUID.randomUUID();
        String name = system(() -> notifications.send(Baobab.notify("branch.closing")
                .to(Recipient.role(auditors), Recipient.user("nobody@x.test"), Recipient.user("TYPO@x.test"))
                .channels("system").subject(subject).request()));
        assertThat(data(name)).contains("\"named_not_users\":2");
    }

    @Test
    void aDatabaseErrorIsNotShownToPeopleReadingTheNotification() {
        assertThat(NotificationService.shortReason("PreparedStatementCallback; SQL [SELECT email FROM \"tabUser\"]; terminating connection"))
                .isEqualTo("A database error stopped writing the deliveries. The server log has the details.");
        assertThat(NotificationService.shortReason("The channel is disabled.")).isEqualTo("The channel is disabled.");
    }

    @Test
    void aPlaceholderThatCanOnlyBeEmptyIsRefused() throws Exception {
        mvc.perform(post("/api/document/NotificationTemplate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template_name\": \"Wrong " + UUID.randomUUID() + "\", \"subject\": \"Task {{ name }} is done\"}")
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().is4xxClientError())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                        Matchers.containsString("{{ doc.name }}")));
    }

    private Broken brokenBean() {
        return context.getBean("brokenSource", Broken.class);
    }

    private void runJobs() {
        for (int i = 0; i < 50 && worker.runNext(); i++) {
            // Each step of a batch is one run: a page, then the job continues.
        }
    }

    private long inbox(String subject) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tabUserNotification WHERE title = ?", Long.class, subject);
    }

    private String stateOf(String name) {
        return jdbc.queryForObject("SELECT status FROM tabNotification WHERE name = ?", String.class, name);
    }

    private String data(String name) {
        Object json = system(() -> Baobab.get("Notification", name).orElseThrow().fieldValue("data_json"));
        return json == null ? "" : String.valueOf(json).replace(" ", "");
    }

    private String role(String roleName) throws Exception {
        return JsonPath.read(mvc.perform(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role_name\": \"" + roleName + "\"}").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void user(String name, String roleId) throws Exception {
        mvc.perform(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email": "%s@example.org", "first_name": "%s", "last_name": "Tester", "primary_role": "%s"}
                        """.formatted(name, name, roleId)).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isCreated());
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }
}
