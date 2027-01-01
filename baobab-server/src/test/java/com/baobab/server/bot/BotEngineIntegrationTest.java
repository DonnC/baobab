package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotResource;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunState;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.bot.BotSignal;
import com.baobab.core.bot.BotStart;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabBotException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The bot engine end to end: steps, keys, bot states, waits, signals, children, try-later, interruptions, auto-pause. */
@SpringBootTest(classes = {BaobabServerApplication.class, BotEngineIntegrationTest.TestBots.class})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BotEngineIntegrationTest {
    static final String TENANT = "default";
    static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    static final AtomicInteger TRIES = new AtomicInteger();

    @Autowired BotRecords records;
    @Autowired BotWaker waker;
    @Autowired GenericDocumentService documents;
    @Autowired MockMvc mvc;

    @TestConfiguration
    static class TestBots {
        @Bean SumBot sumBot() { return new SumBot(); }
        @Bean ParentBot parentBot() { return new ParentBot(); }
        @Bean WaitBot waitBot() { return new WaitBot(); }
        @Bean LaterBot laterBot() { return new LaterBot(); }
        @Bean FailBot failBot() { return new FailBot(); }
        @Bean CallBot callBot() { return new CallBot(); }
        @Bean TestTarget testTarget() { return new TestTarget(); }
        @Bean FileBot fileBot() { return new FileBot(); }
    }

    @BaobabBot(name = "test-files")
    static class FileBot implements Bot {
        public void run(BotRun run) throws Exception {
            Path download = Files.createTempFile("download", ".csv");
            Files.writeString(download, "a,b\n1,2\n");
            String fromDisk = run.attach("download.csv", download);
            String fromStream = run.attach("log.txt", new ByteArrayInputStream("done".getBytes(StandardCharsets.UTF_8)));
            run.result(Map.of("files", List.of(fromDisk, fromStream)));
        }
    }

    @BaobabBot(name = "test-sum", help = "Adds numbers")
    static class SumBot implements Bot {
        public void run(BotRun run) {
            int n = run.input("n", Integer.class);
            Integer doubled = run.step("double", () -> n * 2);
            String text = run.step("describe", () -> "sum is " + (doubled + 1));
            run.result(Map.of("sum", doubled + 1, "text", text));
        }
    }

    @BaobabBot(name = "test-parent")
    static class ParentBot implements Bot {
        public void run(BotRun run) {
            BotRunView child = run.startAndWait("test-sum", null, Duration.ofMinutes(5), Map.of("n", run.input("n", Integer.class)));
            run.result(Map.of("child", child.id(), "childSum", child.result().get("sum"), "state", child.state().label()));
        }
    }

    @BaobabBot(name = "test-wait")
    static class WaitBot implements Bot {
        public void run(BotRun run) {
            BotSignal signal = run.waitFor("approved", Duration.ofHours(1));
            run.result(Map.of("by", signal.data().get("by"), "timedOut", signal.timedOut()));
        }
    }

    /** A resource the later bot opens, so a hold on it parks that bot's runs. */
    static class TestTarget implements BotResource<String> {
        public String name() { return "test-target"; }
        public String open(BotRun run) { return "session"; }
    }

    @BaobabBot(name = "test-later")
    static class LaterBot implements Bot {
        public void run(BotRun run) {
            run.step("call", () -> {
                run.resource("test-target");
                if (TRIES.incrementAndGet() == 1) throw BaobabBotException.tryLater("Target is busy", Duration.ofSeconds(1));
                return "ok";
            });
            run.result(Map.of("tries", TRIES.get()));
        }
    }

    @BaobabBot(name = "test-fail")
    static class FailBot implements Bot {
        public void run(BotRun run) {
            run.step("break", () -> { throw new IllegalStateException("The target said no"); });
        }
    }

    @BaobabBot(name = "test-call")
    static class CallBot implements Bot {
        public void run(BotRun run) {
            String answer = run.step("call", () -> "called");
            run.result(Map.of("answer", answer));
        }
    }

    @BeforeEach
    void setUp() {
        for (String bot : List.of("test-sum", "test-parent", "test-wait", "test-later", "test-fail", "test-call", "test-files")) {
            system(() -> {
                records.updateBot(bot, Map.of("run_as", ADMIN, "state", "On", "runs_at_once", 3, "failures_in_a_row", 0));
                return null;
            });
        }
    }

    @Test
    void aRunKeepsFilesStreamedFromDiskOrAStream() {
        String id = asAdmin(() -> Baobab.bots().start("test-files"));
        BotRunView run = await(id, BotRunState.DONE);
        List<?> files = (List<?>) run.result().get("files");
        assertThat(files).hasSize(2);
        String runId = String.valueOf(system(() -> records.run(id).orElseThrow().getId()));
        for (Object file : files) {
            BaobabDocument stored = system(() -> Baobab.get("File", file.toString()).orElseThrow());
            assertThat(stored.fieldValue("attached_to_type")).isEqualTo("BotRun");
            assertThat(stored.fieldValue("attached_to_id")).isEqualTo(runId);
            assertThat(String.valueOf(stored.fieldValue("folder_path"))).startsWith("Bots/test-files");
        }
    }

    @Test
    void runsItsStepsAndKeepsTheResult() {
        String id = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 4))));
        BotRunView run = await(id, BotRunState.DONE);
        assertThat(run.result()).containsEntry("sum", 9).containsEntry("text", "sum is 9");
        List<BaobabDocument> steps = system(() -> records.steps(id));
        assertThat(steps).extracting(step -> BotRecords.text(step, "step")).containsExactly("double", "describe");
        assertThat(steps).allSatisfy(step -> assertThat(BotRecords.text(step, "status")).isEqualTo("Done"));
    }

    @Test
    void aKeyGivesBackTheUnfinishedRunAndAPausedBotsRunsWaitUntilItIsOn() {
        system(() -> { records.updateBot("test-sum", Map.of("state", "Paused")); return null; });
        String key = "k-" + System.nanoTime();
        String first = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 1)).key(key)));
        String again = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 1)).key(key)));
        assertThat(again).isEqualTo(first);
        awaitWaitingFor(first, "bot:test-sum");
        system(() -> { records.updateBot("test-sum", Map.of("state", "On")); return null; });
        system(() -> waker.wake(TENANT, Instant.now().plusSeconds(1)));
        await(first, BotRunState.DONE);
        String later = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 1)).key(key)));
        assertThat(later).isNotEqualTo(first);
    }

    @Test
    void anOffBotsRunIsSavedAsNotStartedAndCanBeTriedAgain() {
        system(() -> { records.updateBot("test-sum", Map.of("state", "Off")); return null; });
        String id = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 2))));
        assertThat(view(id).state()).isEqualTo(BotRunState.NOT_STARTED);
        assertThat(view(id).reason()).isEqualTo("The bot is off.");
        system(() -> { records.updateBot("test-sum", Map.of("state", "On")); return null; });
        asAdmin(() -> { Baobab.bots().tryAgain(id); return null; });
        assertThat(await(id, BotRunState.DONE).result()).containsEntry("sum", 5);
    }

    @Test
    void aParentWaitsForItsOwnChildAndGetsItsResult() {
        String id = asAdmin(() -> Baobab.bots().start("test-parent", BotStart.input(Map.of("n", 10))));
        BotRunView parent = await(id, BotRunState.DONE);
        assertThat(parent.result()).containsEntry("childSum", 21).containsEntry("state", "Done");
        BotRunView child = view(String.valueOf(parent.result().get("child")));
        assertThat(child.parentRun()).isEqualTo(id);
        assertThat(child.input()).containsEntry("n", 10);
    }

    @Test
    void aRunWaitsForASignalWithoutHoldingAThread() {
        String id = asAdmin(() -> Baobab.bots().start("test-wait"));
        awaitWaitingFor(id, "signal:approved");
        asAdmin(() -> { Baobab.bots().signal(id, "approved", Map.of("by", "lindiwe")); return null; });
        BotRunView done = await(id, BotRunState.DONE);
        assertThat(done.result()).containsEntry("by", "lindiwe").containsEntry("timedOut", false);
    }

    @Test
    void tryLaterParksTheRunAndTheSameStepRunsAgain() {
        TRIES.set(0);
        String id = asAdmin(() -> Baobab.bots().start("test-later"));
        awaitWaitingFor(id, "try-later");
        assertThat(view(id).reason()).isEqualTo("Target is busy");
        sleep(1_200);
        system(() -> waker.wake(TENANT, Instant.now()));
        BotRunView done = await(id, BotRunState.DONE);
        assertThat(done.result()).containsEntry("tries", 2);
        BaobabDocument step = system(() -> records.steps(id)).getFirst();
        assertThat(BotRecords.number(step, "tries", 0)).isEqualTo(2);
    }

    @Test
    void aHoldOnAResourceParksRunsThatOpenIt() {
        TRIES.set(1);
        asAdmin(() -> { Baobab.bots().hold("test-target", Duration.ofMinutes(10), "End of day"); return null; });
        String id = asAdmin(() -> Baobab.bots().start("test-later"));
        awaitWaitingFor(id, "hold:test-target");
        assertThat(view(id).reason()).isEqualTo("Held: End of day");
        asAdmin(() -> { Baobab.bots().release("test-target"); return null; });
        await(id, BotRunState.DONE);
    }

    @Test
    void aHoldOnABotParksItsRuns() {
        asAdmin(() -> { Baobab.bots().hold("test-sum", Duration.ofMinutes(10), "Target down"); return null; });
        String id = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 2))));
        awaitWaitingFor(id, "hold:test-sum");
        assertThat(view(id).reason()).isEqualTo("Held: Target down");
        asAdmin(() -> { Baobab.bots().release("test-sum"); return null; });
        await(id, BotRunState.DONE);
    }

    @Test
    void anInterruptedStepWithoutACheckNeedsCheckingThenTryAgainRunsIt() {
        system(() -> { records.updateBot("test-call", Map.of("state", "Paused")); return null; });
        String id = asAdmin(() -> Baobab.bots().start("test-call"));
        awaitWaitingFor(id, "bot:test-call");
        system(() -> records.newStep(Map.of("run", id, "seq", 1, "step", "call", "occurrence", 0, "status", "Running", "tries", 1)));
        system(() -> { records.updateBot("test-call", Map.of("state", "On")); return null; });
        system(() -> waker.wake(TENANT, Instant.now().plusSeconds(1)));
        BotRunView checking = await(id, BotRunState.NEEDS_CHECKING);
        assertThat(checking.reason()).contains("\"call\" was interrupted");
        asAdmin(() -> { Baobab.bots().tryAgain(id); return null; });
        assertThat(await(id, BotRunState.DONE).result()).containsEntry("answer", "called");
    }

    @Test
    void aQueuedRunCanBeStopped() {
        system(() -> { records.updateBot("test-sum", Map.of("state", "Paused")); return null; });
        String id = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 1))));
        asAdmin(() -> { Baobab.bots().stop(id); return null; });
        assertThat(view(id).state()).isEqualTo(BotRunState.STOPPED);
        assertThat(view(id).reason()).isEqualTo("Stopped by " + ADMIN + ".");
    }

    @Test
    void aBotPausesItselfAfterFailuresInARow() {
        system(() -> { records.updateBot("test-fail", Map.of("pause_after_failures", 2)); return null; });
        String first = asAdmin(() -> Baobab.bots().start("test-fail"));
        assertThat(await(first, BotRunState.FAILED).reason()).isEqualTo("IllegalStateException: The target said no");
        String second = asAdmin(() -> Baobab.bots().start("test-fail"));
        await(second, BotRunState.FAILED);
        BaobabDocument bot = system(() -> records.bot("test-fail").orElseThrow());
        assertThat(BotRecords.text(bot, "state")).isEqualTo("Paused");
        assertThat(BotRecords.number(bot, "failures_in_a_row", 0)).isEqualTo(2);
    }

    @Test
    void theCodeFieldsComeFromCodeAndASaveCannotChangeThem() {
        BaobabDocument bot = system(() -> records.bot("test-sum").orElseThrow());
        assertThat(BotRecords.text(bot, "description")).isEqualTo("Adds numbers");
        asAdmin(() -> documents.save(documents.applyInput("Bot", documents.getDocument("Bot", "test-sum").orElseThrow(),
                Map.of("description", "Changed", "runs_at_once", 2))));
        BaobabDocument after = system(() -> records.bot("test-sum").orElseThrow());
        assertThat(BotRecords.text(after, "description")).isEqualTo("Adds numbers");
        assertThat(BotRecords.number(after, "runs_at_once", 0)).isEqualTo(2);
    }

    // ---------------------------------------------------------------- REST

    @Test
    void restStartsARunWithAKeyAndOnlyForPeopleAllowedToStartBots() throws Exception {
        String key = "rest-" + System.nanoTime();
        String body = "{\"input\": {\"n\": 3}, \"key\": \"" + key + "\"}";
        String id = JsonPath.read(as(post("/api/bots/test-sum/runs").contentType(MediaType.APPLICATION_JSON).content(body), ADMIN)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.bot").value("test-sum"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(await(id, BotRunState.DONE).result()).containsEntry("sum", 7);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = person("Clerk " + suffix, "clerk-" + suffix + "@example.org", "");
        as(post("/api/bots/test-sum/runs").contentType(MediaType.APPLICATION_JSON).content(body), clerk).andExpect(status().isForbidden());
        String starter = person("Starter " + suffix, "starter-" + suffix + "@example.org", "start");
        as(post("/api/bots/test-sum/runs").contentType(MediaType.APPLICATION_JSON).content("{\"input\": {\"n\": 1}}"), starter)
                .andExpect(status().isCreated());
        as(post("/api/bots/test-sum/runs").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reference_type\": \"Bot\"}"), ADMIN).andExpect(status().isBadRequest());
    }

    @Test
    void restSignalsStopsAndRefusesUnknownCommands() throws Exception {
        String waiting = asAdmin(() -> Baobab.bots().start("test-wait"));
        awaitWaitingFor(waiting, "signal:approved");
        command(waiting, "{\"command\": \"signal\", \"signal\": \"approved\", \"data\": {\"by\": \"rest\"}}").andExpect(status().isOk());
        assertThat(await(waiting, BotRunState.DONE).result()).containsEntry("by", "rest");

        system(() -> { records.updateBot("test-sum", Map.of("state", "Paused")); return null; });
        String queued = asAdmin(() -> Baobab.bots().start("test-sum", BotStart.input(Map.of("n", 1))));
        command(queued, "{\"command\": \"stop\"}").andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Stopped"));
        command(queued, "{\"command\": \"stop\"}").andExpect(status().isConflict());
        command(queued, "{\"command\": \"explode\"}").andExpect(status().isBadRequest());
    }

    private ResultActions command(String run, String body) throws Exception {
        return as(post("/api/bots/runs/" + run + "/commands").contentType(MediaType.APPLICATION_JSON).content(body), ADMIN);
    }

    /** A person whose role reads bots and runs, with these Bot actions. */
    private String person(String roleName, String email, String botActions) throws Exception {
        String role = create("Role", "{\"role_name\": \"" + roleName + "\"}");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"core\", \"has_access\": true}");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"core\", \"document_type\": \"Bot\", \"has_access\": true, \"has_read\": true, \"actions\": \"" + botActions + "\"}");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"core\", \"document_type\": \"BotRun\", \"has_access\": true, \"has_read\": true}");
        create("User", "{\"email\": \"" + email + "\", \"first_name\": \"Test\", \"primary_role\": \"" + role + "\"}");
        return email;
    }

    private String create(String type, String body) throws Exception {
        return JsonPath.read(as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(body), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }

    // ---------------------------------------------------------------- helpers

    private BotRunView view(String id) {
        return system(() -> Baobab.bots().get(id).orElseThrow());
    }

    private BotRunView await(String id, BotRunState state) {
        long until = System.currentTimeMillis() + 30_000;
        BotRunView last = null;
        while (System.currentTimeMillis() < until) {
            last = view(id);
            if (last.state() == state) return last;
            sleep(100);
        }
        throw new AssertionError("Run " + id + " is " + (last == null ? "missing" : last.state() + " (" + last.reason() + ")") + ", not " + state);
    }

    private void awaitWaitingFor(String id, String waitingFor) {
        long until = System.currentTimeMillis() + 30_000;
        String last = "";
        while (System.currentTimeMillis() < until) {
            last = system(() -> BotRecords.text(records.run(id).orElseThrow(), "waiting_for"));
            if (waitingFor.equals(last)) return;
            sleep(100);
        }
        throw new AssertionError("Run " + id + " waits for \"" + last + "\", not " + waitingFor);
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }

    private static <T> T asAdmin(Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution(TENANT, ADMIN, Set.of(), false), work);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
