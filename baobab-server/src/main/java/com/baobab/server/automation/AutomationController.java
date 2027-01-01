package com.baobab.server.automation;

import java.util.Objects;
import com.baobab.core.security.TenantContext;
import com.baobab.core.automation.*;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping(value = "/api/automation", headers = "X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
/**
 * The automation API, experimental: six endpoints in all, the rest is the ordinary document API.
 *
 * <ul>
 *   <li>{@code POST /api/automation/bots}: register an external bot.</li>
 *   <li>{@code POST /api/automation/runs}: start a run.</li>
 *   <li>{@code POST /api/automation/runs/{id}/commands}: pause, resume, stop, retry and the other operator commands.</li>
 *   <li>{@code POST /api/automation/work} and {@code /work/{assignment}}: the worker protocol
 *       ({@link AutomationWorkController}).</li>
 *   <li>{@code GET /api/automation/overview}: the home summary ({@link AutomationMonitoring}).</li>
 *   <li>Runs and bots are read, filtered and paged as the documents {@code AutomationRun} and {@code AutomationBot}.</li>
 * </ul>
 */
public class AutomationController extends AutomationEndpoint {
    private final AutomationEngine engine;
    private final JdbcAutomationStore store;
    private final ObjectProvider<AutomationDefinition> definitions;
    private AutomationCatalog catalog;
    @Autowired(required=false)
    void catalog(AutomationCatalog value) { catalog = value; }
    private AutomationBots bots;
    @Autowired(required=false)
    void bots(AutomationBots value) { bots = value; }
    private List<AutomationDefinition> registeredDefinitions() { return catalog == null ? definitions.orderedStream().toList() : catalog.definitions(); }
    private final ObjectMapper mapper;
    public AutomationController(AutomationEngine engine, JdbcAutomationStore store, ObjectProvider<AutomationDefinition> definitions,
            ObjectMapper mapper) {
        this.engine = engine; this.store = store; this.definitions = definitions; this.mapper = mapper;
    }
    /** A start request; see {@link #submit}. */
    public record Submission(String workflow, String version, String instanceKey, Map<String, Object> input,
                             String referenceType, String reference, String parentRun) {
        public Submission(String workflow, String version, String instanceKey, Map<String, Object> input) {
            this(workflow, version, instanceKey, input, null, null, null);
        }
    }

    /**
     * Registers an external bot: either a full {@code definition} (steps with pinned implementation ids) or a
     * {@code descriptor} as written in the bot's rpa.json (steps name an implementation key; the server pins each as
     * {@code name.step@version}). {@code principal} is the Baobab user the bot's worker signs in as.
     */
    public record BotRegistration(AutomationDefinition definition, Map<String, Object> descriptor, String principal, String runtime) {}
    private static final Pattern STEP_KEY = Pattern.compile("[a-zA-Z0-9_.-]{1,80}");

    @PostMapping("/bots") public AutomationCatalog.Registration register(@RequestBody BotRegistration body) {
        operator();
        if (catalog == null) throw new IllegalStateException("External bot registration is unavailable");
        if (body == null || (body.definition() == null) == (body.descriptor() == null))
            throw new AutomationValidationException("INVALID_BOT", "Send either a definition or a descriptor");
        AutomationDefinition definition = body.definition() != null ? body.definition() : fromDescriptor(body.descriptor());
        return catalog.register(new AutomationCatalog.Registration(definition, body.principal(), body.runtime()), engine);
    }

    @SuppressWarnings("unchecked")
    private AutomationDefinition fromDescriptor(Map<String, Object> source) {
        var descriptor = new LinkedHashMap<String, Object>(source);
        if (!(descriptor.get("name") instanceof String name) || !(descriptor.get("version") instanceof String version)
                || !(descriptor.get("nodes") instanceof Map<?, ?> nodes) || nodes.isEmpty())
            throw new AutomationValidationException("INVALID_DESCRIPTOR", "A descriptor needs a name, a version and steps");
        var pinned = new LinkedHashMap<String, Object>();
        for (var entry : nodes.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> node) || !(node.get("implementation") instanceof String step) || !STEP_KEY.matcher(step).matches())
                throw new AutomationValidationException("INVALID_STEP", "Each step needs an implementation key of letters, digits, '.', '_' or '-'");
            var copy = new LinkedHashMap<String, Object>((Map<String, Object>) node);
            copy.put("implementation", name + "." + step + "@" + version);
            pinned.put(String.valueOf(entry.getKey()), copy);
        }
        descriptor.put("nodes", pinned);
        try {
            return mapper.convertValue(descriptor, AutomationDefinition.class);
        } catch (IllegalArgumentException | JacksonException invalid) {
            throw new AutomationValidationException("INVALID_DESCRIPTOR", "The descriptor is not a valid workflow: check its start, steps, outcomes and ends");
        }
    }

    /**
     * Starts a bot by name; without a version, its latest. The same business key ({@code instanceKey}) starts one run
     * however often it is sent. {@code reference} is the document's name or id; {@code parentRun} links a child run.
     */
    @PostMapping("/runs") public AutomationRun submit(@RequestBody Submission body) {
        var definition = resolve(body.workflow(), body.version());
        var origin = AutomationStartAuthorization.authorize(definition, body.parentRun(), body.referenceType(), body.reference(),
                TenantContext.requireCurrent().roles());
        definition.nodes().values().stream().map(AutomationDefinition.Node::resource).filter(Objects::nonNull).distinct().forEach(store::registerResource);
        return engine.submit(definition, body.instanceKey(), body.input(), origin);
    }

    /**
     * Something an operator asks of one run. {@code command} is one of {@link #COMMANDS}; the other fields are what
     * that command needs: {@code evidence} (why, for retry, reconcile, cleanup and retry-delivery), {@code at} (deadline),
     * {@code eventId}, {@code key} and {@code expiresAt} (event), {@code delivery} (retry-delivery),
     * {@code expectedRevision} and {@code data} (data), {@code effectConfirmed} and {@code result} (reconcile).
     */
    public record Command(String command, String evidence, String at, String eventId, String key, String expiresAt,
                          String delivery, Long expectedRevision, Map<String, Object> data, Boolean effectConfirmed, StepResult result) {}
    public static final Set<String> COMMANDS = Set.of("pause", "resume", "stop", "retry", "reconcile", "cleanup", "event",
            "deadline", "retry-delivery", "data");

    @PostMapping("/runs/{id}/commands") public AutomationRun command(@PathVariable String id, @RequestBody Command body) {
        operator();
        String command = body == null || body.command() == null ? "" : body.command();
        return switch (command) {
            case "pause" -> engine.control(id, AutomationRun.Control.PAUSE);
            case "resume" -> engine.control(id, AutomationRun.Control.RUN);
            case "stop" -> engine.control(id, AutomationRun.Control.STOP);
            case "retry" -> engine.retryBlocked(id, body.evidence());
            case "reconcile" -> engine.reconcile(id, Boolean.TRUE.equals(body.effectConfirmed()), body.result(), body.evidence());
            case "cleanup" -> engine.confirmResourceCleanup(id, body.evidence());
            case "event" -> body.expiresAt() == null ? engine.event(id, body.eventId(), body.key())
                    : engine.event(id, body.eventId(), body.key(), body.expiresAt());
            case "deadline" -> engine.deadline(id, body.at());
            case "retry-delivery" -> engine.retryDelivery(id, body.delivery(), body.evidence());
            case "data" -> {
                if (body.expectedRevision() == null) throw new AutomationValidationException("INVALID_COMMAND", "data needs expectedRevision");
                yield engine.updateData(id, body.expectedRevision(), body.data());
            }
            default -> throw new AutomationValidationException("INVALID_COMMAND",
                    "command is one of " + String.join(", ", COMMANDS.stream().sorted().toList()));
        };
    }

    AutomationDefinition resolve(String name, String version) {
        if (bots != null) return bots.resolve(name, version);
        var matches = registeredDefinitions().stream().filter(d -> d.name().equals(name) && d.version().equals(version)).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("Exactly one registered definition required");
        return matches.get(0);
    }

    private void operator() {
        AutomationAuthorization.operator();
    }
}
