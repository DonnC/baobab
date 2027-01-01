package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Bots from the command line, through the same REST as Desk and other systems: the bots and runs are read as the
 * AutomationBot and AutomationRun documents, runs start with {@code POST /api/automation/runs}, and operator commands
 * go to {@code POST /api/automation/runs/{id}/commands}.
 */
@Command(name = "bot", description = "List bots, start them, and watch and control their runs (automation must be on).",
        subcommands = {BotCommands.ListBots.class, BotCommands.Start.class, BotCommands.Runs.class, BotCommands.Show.class, BotCommands.Control.class})
final class BotCommands {

    private BotCommands() {
    }

    @Command(name = "list", description = "The bots this workspace has, and what each works on.")
    static final class ListBots implements Callable<Integer> {
        @Option(names = "--search", description = "Only bots whose name, title, description or app contains this.")
        String search;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            String text = search == null ? "" : search.toLowerCase(Locale.ROOT);
            List<List<String>> rows = new ArrayList<>();
            for (Map<String, Object> bot : rows(new Api(target).get("/api/document/AutomationBot?limit=200"))) {
                String haystack = String.join(" ", text(bot.get("workflow")), text(bot.get("title")), text(bot.get("description")), text(bot.get("app")))
                        .toLowerCase(Locale.ROOT);
                if (!text.isBlank() && !haystack.contains(text)) continue;
                rows.add(List.of(text(bot.get("workflow")), text(bot.get("version")), text(bot.get("title")), text(bot.get("runtime")),
                        text(bot.get("documents")), text(bot.get("principal"))));
            }
            if (rows.isEmpty()) {
                Terminal.say("No bots" + (text.isBlank() ? "." : " match \"" + search + "\"."));
                return 0;
            }
            Terminal.table(List.of("Bot", "Version", "Title", "Runs in", "Works on", "Worker signs in as"), rows);
            return 0;
        }
    }

    @Command(name = "start", description = "Start a bot. The same --key starts one run however often it is sent.")
    static final class Start implements Callable<Integer> {
        @Parameters(paramLabel = "BOT", description = "The bot's name, as `baobab bot list` shows it.")
        String bot;

        @Option(names = "--version", description = "A version; the latest when left out.")
        String version;

        @Option(names = "--key", description = "The business key, such as an application number. A new one each time when left out.")
        String key;

        @Option(names = "--input", description = "The run's input as JSON, or @file to read it from a file.")
        String input;

        @Option(names = "--reference", paramLabel = "TYPE/NAME", description = "The document the run is about, such as Supplier/SUP-0042. You need to be able to edit it.")
        String reference;

        @Option(names = "--parent", description = "The run this one is part of.")
        String parent;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("workflow", bot);
            if (version != null) body.put("version", version);
            body.put("instanceKey", key == null || key.isBlank() ? "cli:" + UUID.randomUUID() : key);
            body.put("input", input(input));
            if (reference != null) {
                int slash = reference.indexOf('/');
                if (slash < 1 || slash == reference.length() - 1) throw new BaobabValidationException("Give --reference as TYPE/NAME, such as Supplier/SUP-0042.");
                body.put("referenceType", reference.substring(0, slash));
                body.put("reference", reference.substring(slash + 1));
            }
            if (parent != null) body.put("parentRun", parent);
            Map<String, Object> run = map(new Api(target).post("/api/automation/runs", body));
            Terminal.ok("Run " + run.get("id") + " is " + text(run.get("state")).toLowerCase(Locale.ROOT) + ". Follow it with: baobab bot run " + run.get("id"));
            return 0;
        }
    }

    @Command(name = "runs", description = "Runs, newest first.")
    static final class Runs implements Callable<Integer> {
        @Option(names = "--bot", description = "Only this bot's runs.")
        String bot;

        @Option(names = "--state", description = "Only runs in this state, such as BLOCKED or PAUSED.")
        String state;

        @Option(names = "--limit", defaultValue = "20", description = "How many (1 to 200, default: ${DEFAULT-VALUE}).")
        int limit;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            if (limit < 1 || limit > 200) throw new BaobabValidationException("--limit is 1 to 200.");
            StringBuilder path = new StringBuilder("/api/document/AutomationRun?limit=").append(limit);
            if (bot != null) path.append("&workflow=").append(Api.encode(bot));
            if (state != null) path.append("&state=").append(Api.encode(state.toUpperCase(Locale.ROOT)));
            List<List<String>> rows = new ArrayList<>();
            for (Map<String, Object> run : rows(new Api(target).get(path.toString()))) {
                rows.add(List.of(text(run.get("name")), text(run.get("workflow")), text(run.get("state")), text(run.get("node")),
                        text(run.get("instance_key")), text(run.get("reason"))));
            }
            if (rows.isEmpty()) {
                Terminal.say("No runs.");
                return 0;
            }
            Terminal.table(List.of("Run", "Bot", "State", "Step", "Key", "Why"), rows);
            return 0;
        }
    }

    @Command(name = "run", description = "One run: where it is, why, and what happened so far.")
    static final class Show implements Callable<Integer> {
        @Parameters(paramLabel = "RUN", description = "The run's id.")
        String id;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            Map<String, Object> run = map(new Api(target).get("/api/document/AutomationRun/" + Api.encode(id)));
            Terminal.say(text(run.get("workflow")) + "@" + text(run.get("version")) + "  " + text(run.get("state"))
                    + (run.get("node") == null ? "" : " at " + run.get("node")));
            if (run.get("reason") != null) Terminal.say("Why: " + run.get("reason"));
            if (run.get("reference_type") != null) Terminal.say("About: " + run.get("reference_type") + " " + run.get("reference_id"));
            Object history = run.get("history") instanceof String json && !json.isBlank() ? BaobabJsonUtils.fromJson(json, List.class) : List.of();
            List<?> events = (List<?>) history;
            List<List<String>> rows = new ArrayList<>();
            for (Object event : events.subList(Math.max(0, events.size() - 15), events.size())) {
                if (event instanceof Map<?, ?> entry) rows.add(List.of(text(entry.get("at")), text(entry.get("type")), text(entry.get("detail")), text(entry.get("actor"))));
            }
            if (!rows.isEmpty()) Terminal.table(List.of("When", "What", "Detail", "Who"), rows);
            return 0;
        }
    }

    @Command(name = "control", description = "Ask a run to pause, resume or stop, or repair it: retry, reconcile, cleanup, event, deadline, retry-delivery.")
    static final class Control implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "RUN", description = "The run's id.")
        String id;

        @Parameters(index = "1", paramLabel = "COMMAND", description = "pause, resume, stop, retry, reconcile, cleanup, event, deadline or retry-delivery.")
        String command;

        @Option(names = "--evidence", description = "Why: what you checked (needed for retry, reconcile, cleanup and retry-delivery).")
        String evidence;

        @Option(names = "--at", description = "For deadline: when, as 2027-01-31T17:00:00Z.")
        String at;

        @Option(names = "--event", description = "For event: the event's id.")
        String event;

        @Option(names = "--key", description = "For event: the key the run waits on.")
        String key;

        @Option(names = "--delivery", description = "For retry-delivery: the delivery's id.")
        String delivery;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("command", command.toLowerCase(Locale.ROOT));
            if (evidence != null) body.put("evidence", evidence);
            if (at != null) body.put("at", at);
            if (event != null) body.put("eventId", event);
            if (key != null) body.put("key", key);
            if (delivery != null) body.put("delivery", delivery);
            Map<String, Object> run = map(new Api(target).post("/api/automation/runs/" + Api.encode(id) + "/commands", body));
            Terminal.ok("Run " + id + " is " + text(run.get("state")).toLowerCase(Locale.ROOT)
                    + ("RUN".equals(run.get("control")) ? "." : ", asked to " + text(run.get("control")).toLowerCase(Locale.ROOT) + "."));
            return 0;
        }
    }

    /** JSON text, @file, or nothing. */
    static Map<String, Object> input(String value) {
        if (value == null || value.isBlank()) return Map.of();
        String json = value;
        if (value.startsWith("@")) {
            try {
                json = Files.readString(Path.of(value.substring(1)));
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
        try {
            return BaobabJsonUtils.toMap(json);
        } catch (RuntimeException invalid) {
            throw new BaobabValidationException("--input is not a JSON object.");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object answer) {
        return answer instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object answer) {
        return answer instanceof Map<?, ?> value ? (Map<String, Object>) value : Map.of();
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }
}
