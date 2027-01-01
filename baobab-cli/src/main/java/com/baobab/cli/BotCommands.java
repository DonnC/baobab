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
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * Bots from the command line, through the same REST as Desk and other systems: bots, runs and steps are read as the
 * Bot, BotRun and BotRunStep documents, runs start with {@code POST /api/bots/{bot}/runs}, and controls go to
 * {@code POST /api/bots/runs/{id}/commands}.
 */
@Command(name = "bot", description = "List bots, start them, and watch and control their runs.",
        subcommands = {BotCommands.ListBots.class, BotCommands.Start.class, BotCommands.Runs.class, BotCommands.Show.class, BotCommands.Control.class})
final class BotCommands {
    static final List<String> COMMANDS = List.of("pause", "resume", "stop", "try-again", "signal");

    private BotCommands() {
    }

    @Command(name = "list", description = "The bots this workspace has, and what each works on.")
    static final class ListBots implements Callable<Integer> {
        @Option(names = "--search", description = "Only bots whose name, label, description or app contains this.")
        String search;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            String text = search == null ? "" : search.toLowerCase(Locale.ROOT);
            List<List<String>> rows = new ArrayList<>();
            for (Map<String, Object> bot : rows(new Api(target).get("/api/document/Bot?limit=1000&order_by=bot_name&order=asc"))) {
                String haystack = String.join(" ", text(bot.get("bot_name")), text(bot.get("label")), text(bot.get("description")), text(bot.get("app")))
                        .toLowerCase(Locale.ROOT);
                if (!text.isBlank() && !haystack.contains(text)) continue;
                rows.add(List.of(text(bot.get("bot_name")), text(bot.get("label")), text(bot.get("state")), text(bot.get("app")),
                        text(bot.get("documents")), text(bot.get("uses"))));
            }
            if (rows.isEmpty()) {
                Terminal.say("No bots" + (text.isBlank() ? "." : " match \"" + search + "\"."));
                return 0;
            }
            Terminal.table(List.of("Bot", "Label", "State", "App", "Works on", "Uses"), rows);
            return 0;
        }
    }

    @Command(name = "start", description = "Start a bot. While a run with the same --key is unfinished, you get that run back.")
    static final class Start implements Callable<Integer> {
        @Parameters(paramLabel = "BOT", description = "The bot's name, as `baobab bot list` shows it.")
        String bot;

        @Option(names = "--key", description = "A business key, such as an application number.")
        String key;

        @Option(names = "--input", description = "The run's input as JSON, or @file to read it from a file.")
        String input;

        @Option(names = "--record", paramLabel = "TYPE/NAME", description = "The record the run is about, such as Supplier/SUP-0042.")
        String record;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("input", input(input));
            if (key != null && !key.isBlank()) body.put("key", key);
            if (record != null) {
                int slash = record.indexOf('/');
                if (slash < 1 || slash == record.length() - 1) throw new BaobabValidationException("Give --record as TYPE/NAME, such as Supplier/SUP-0042.");
                body.put("reference_type", record.substring(0, slash));
                body.put("reference_name", record.substring(slash + 1));
            }
            Map<String, Object> run = map(new Api(target).post("/api/bots/" + Api.encode(bot) + "/runs", body));
            Terminal.ok("Run " + run.get("id") + " is " + text(run.get("state")).toLowerCase(Locale.ROOT) + ". Follow it with: baobab bot run " + run.get("id"));
            return 0;
        }
    }

    @Command(name = "runs", description = "Runs, newest first.")
    static final class Runs implements Callable<Integer> {
        @Option(names = "--bot", description = "Only this bot's runs.")
        String bot;

        @Option(names = "--state", description = "Only runs in this state, such as Waiting or \"Needs checking\".")
        String state;

        @Option(names = "--limit", defaultValue = "20", description = "How many (1 to 200, default: ${DEFAULT-VALUE}).")
        int limit;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            if (limit < 1 || limit > 200) throw new BaobabValidationException("--limit is 1 to 200.");
            Api api = new Api(target);
            List<List<Object>> filters = new ArrayList<>();
            // A link holds the Bot record's id.
            if (bot != null) filters.add(List.of("bot", "=", text(map(api.get("/api/document/Bot/" + Api.encode(bot))).get("id"))));
            if (state != null) filters.add(List.of("state", "=", state));
            String path = "/api/document/BotRun?limit=" + limit + "&order_by=created_at&order=desc"
                    + (filters.isEmpty() ? "" : "&filters=" + Api.encode(BaobabJsonUtils.toJson(filters)));
            List<List<String>> rows = new ArrayList<>();
            for (Map<String, Object> run : rows(api.get(path))) {
                rows.add(List.of(text(run.get("name")), text(run.get("state")), text(run.get("run_key")), about(run), text(run.get("reason"))));
            }
            if (rows.isEmpty()) {
                Terminal.say("No runs.");
                return 0;
            }
            Terminal.table(List.of("Run", "State", "Key", "About", "Why"), rows);
            return 0;
        }
    }

    @Command(name = "run", description = "One run: where it stands, why, and its steps so far.")
    static final class Show implements Callable<Integer> {
        @Parameters(paramLabel = "RUN", description = "The run's id, such as BR-20270101-000001.")
        String id;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            Api api = new Api(target);
            Map<String, Object> run = map(api.get("/api/document/BotRun/" + Api.encode(id)));
            Terminal.say(text(run.get("name")) + "  " + text(run.get("state")));
            if (run.get("reason") != null) Terminal.say("Why: " + run.get("reason"));
            if (!about(run).isBlank()) Terminal.say("About: " + about(run));
            if (run.get("waiting_for") != null) Terminal.say("Waiting for: " + run.get("waiting_for"));
            String filters = Api.encode(BaobabJsonUtils.toJson(List.of(List.of("run", "=", text(run.get("id"))))));
            List<List<String>> rows = new ArrayList<>();
            for (Map<String, Object> step : rows(api.get("/api/document/BotRunStep?limit=200&order_by=seq&order=asc&filters=" + filters))) {
                rows.add(List.of(text(step.get("seq")), text(step.get("step")), text(step.get("status")), text(step.get("tries")), text(step.get("note"))));
            }
            if (!rows.isEmpty()) Terminal.table(List.of("#", "Step", "Status", "Tries", "Note"), rows);
            return 0;
        }
    }

    @Command(name = "control", description = "Pause, resume, stop or try again a run, or send it a signal.")
    static final class Control implements Callable<Integer> {
        @Parameters(index = "0", paramLabel = "RUN", description = "The run's id.")
        String id;

        @Parameters(index = "1", paramLabel = "COMMAND", description = "pause, resume, stop, try-again or signal.")
        String command;

        @Option(names = "--signal", description = "For signal: the signal's name, as the bot waits for it.")
        String signal;

        @Option(names = "--data", description = "For signal: data as JSON, or @file.")
        String data;

        @Mixin
        Api.Target target;

        @Override
        public Integer call() {
            String name = command.toLowerCase(Locale.ROOT);
            if (!COMMANDS.contains(name)) throw new BaobabValidationException("COMMAND is one of " + String.join(", ", COMMANDS) + ".");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("command", name);
            if ("signal".equals(name)) {
                if (signal == null || signal.isBlank()) throw new BaobabValidationException("Give --signal with the signal's name.");
                body.put("signal", signal);
                body.put("data", input(data));
            }
            Map<String, Object> run = map(new Api(target).post("/api/bots/runs/" + Api.encode(id) + "/commands", body));
            Terminal.ok("Run " + id + " is " + text(run.get("state")).toLowerCase(Locale.ROOT) + ".");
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
            throw new BaobabValidationException("Not a JSON object: " + value);
        }
    }

    private static String about(Map<String, Object> run) {
        return run.get("reference_type") == null ? "" : run.get("reference_type") + " " + text(run.get("reference_name"));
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
