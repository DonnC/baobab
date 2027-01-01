package com.baobab.server.automation;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.Baobab;
import com.baobab.core.controller.BaobabActions;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import tools.jackson.core.JacksonException;
import com.baobab.core.automation.AutomationRun;
import com.baobab.core.automation.JdbcAutomationStore;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Automation runs and bots as read-only documents, so Desk lists, filters, permissions, record scopes and the
 * document API work for them like for any other document. Only automation commands change a run.
 */
@Configuration
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
@BaobabActions(document = AutomationDocuments.RUN, value = AutomationAuthorization.OPERATE)
public class AutomationDocuments {
    static final String RUN = BaobabConstants.Resources.AUTOMATION_RUN;
    static final String BOT = BaobabConstants.Resources.AUTOMATION_BOT;
    private static final int LIST_LIMIT = 1000;

    /** Registered after core metadata loads (50) and before permissions are seeded (225). */
    @Bean @Order(55)
    ApplicationRunner automationDocumentRegistration(BResourceRegistry registry, ObjectMapper mapper) {
        return ignored -> {
            for (String document : List.of(RUN, BOT)) {
                var resource = new ClassPathResource("com/baobab/server/automation/metadata/" + document + ".bresource.json");
                try (var stream = resource.getInputStream()) {
                    registry.register(mapper.readValue(stream, BResourceDefinition.class));
                }
            }
        };
    }

    /**
     * After the framework seeds security (225): two roles to start from. Reading runs and bots is their ordinary read
     * permission; everything that changes a run needs the {@code operate} action. Administrators can change these rules
     * in Desk, or give the same permissions to roles of their own.
     */
    @Bean @Order(230)
    ApplicationRunner automationRoles(BaobabSecurityBootstrapper security) {
        return ignored -> {
            for (String tenant : security.seededTenants()) {
                security.ensureRole(tenant, "Automation Operator", "Start, pause, resume, stop and reconcile automation runs.",
                        List.of(module(), read(RUN, Set.of(AutomationAuthorization.OPERATE)), read(BOT, Set.of())));
                security.ensureRole(tenant, "Automation Viewer", "See automation runs and bots, without their data.",
                        List.of(module(), read(RUN, Set.of()), read(BOT, Set.of())));
            }
        };
    }

    private static BaobabSecurityBootstrapper.RoleGrant module() {
        return new BaobabSecurityBootstrapper.RoleGrant("core", null, false, false, false, false, false, Set.of());
    }

    private static BaobabSecurityBootstrapper.RoleGrant read(String document, Set<String> actions) {
        return new BaobabSecurityBootstrapper.RoleGrant("core", document, true, false, false, false, false, actions);
    }

    @Bean DocumentPersistenceAdapter automationRunDocuments(JdbcAutomationStore store, ObjectMapper mapper) {
        return new RunAdapter(store, mapper);
    }

    @Bean DocumentPersistenceAdapter automationBotDocuments(AutomationBots bots, ObjectMapper mapper) {
        return new BotAdapter(bots, mapper);
    }

    /** Shared read-only behaviour. */
    private abstract static class ReadOnlyAdapter implements DocumentPersistenceAdapter {
        private final ObjectMapper json;

        ReadOnlyAdapter(ObjectMapper mapper) { this.json = mapper.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build(); }

        @Override
        public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document) {
            throw new BaobabPermissionDeniedException(definition.resourceLabel() + " records change only through automation commands");
        }

        @Override
        public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name) {
            throw new BaobabPermissionDeniedException(definition.resourceLabel() + " records change only through automation commands");
        }

        @Override
        public <T extends BaobabDocument> Optional<T> findById(BResourceDefinition definition, Class<T> documentClass, UUID id) {
            return getDocument(definition, documentClass, id.toString());
        }

        /** Equality filters only, on the given fields; anything else is refused rather than silently ignored. */
        static Map<String, String> equalities(List<FilterCriterion> filters, Set<String> allowed) {
            var result = new LinkedHashMap<String, String>();
            for (var filter : filters == null ? List.<FilterCriterion>of() : filters) {
                if (filter.operator() != SqlFilterOperator.EQ || !allowed.contains(filter.field()))
                    throw new IllegalArgumentException("Cannot filter by " + filter.field());
                result.put(filter.field(), String.valueOf(filter.value()));
            }
            return result;
        }

        String text(Object value) {
            try {
                return value == null ? null : json.writeValueAsString(value);
            } catch (JacksonException failure) {
                throw new IllegalStateException("Cannot show automation value", failure);
            }
        }

        static <T extends BaobabDocument> T document(Class<T> type, String name, UUID id, Map<String, Object> values) {
            var document = new GenericDocument();
            document.setName(name);
            document.setId(id);
            document.setTenantId(TenantContext.requireTenantId());
            document.setData(values);
            return type.cast(document);
        }
    }

    static final class RunAdapter extends ReadOnlyAdapter {
        private static final Set<String> FILTERS = Set.of("name", "workflow", "version", "state", "control", "node", "actor",
                "instance_key", "parent_run", "root_run", "reference_type", "reference_id", "reference_name");
        private final JdbcAutomationStore store;

        RunAdapter(JdbcAutomationStore store, ObjectMapper mapper) {
            super(mapper);
            this.store = store;
        }

        @Override public String key() { return "automation-runs"; }

        @Override
        public <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> type, String name) {
            // One run: its history, evidence, deliveries and attempts too, as Desk's run page shows them.
            String tenant = TenantContext.requireTenantId();
            return store.find(tenant, name).map(found -> store.get(tenant, found.id)).map(run -> toDocument(type, run, true, null));
        }

        @Override
        public <T extends BaobabDocument> List<T> getList(BResourceDefinition definition, Class<T> type, List<FilterCriterion> filters, int limit, int offset) {
            var columns = equalities(filters, FILTERS);
            // Runs keep the record's id; a caller that knows its name gets it resolved here, as themselves, so a
            // record outside their reach matches nothing.
            String referenceName = columns.remove("reference_name");
            if (referenceName != null) {
                String referenceType = columns.get("reference_type");
                if (referenceType == null) throw new BaobabValidationException("reference_name needs reference_type");
                var record = Baobab.get(referenceType, referenceName);
                if (record.isEmpty()) return List.of();
                columns.put("reference_id", String.valueOf(record.get().getId()));
            }
            String id = columns.remove("name");
            if (id != null) return store.find(TenantContext.requireTenantId(), id)
                    .filter(run -> columns.entrySet().stream().allMatch(c -> c.getValue().equals(column(run, c.getKey()))))
                    .map(run -> List.of(toDocument(type, run, false, null))).orElse(List.of());
            var runs = store.find(TenantContext.requireTenantId(), columns, Math.min(Math.max(limit, 1), LIST_LIMIT), Math.max(offset, 0));
            // One query for the whole page, not one per run.
            var pending = store.pendingDeliveries(runs.stream().map(run -> run.id).toList());
            return runs.stream().map(run -> toDocument(type, run, false, pending.getOrDefault(run.id, 0L))).toList();
        }

        private <T extends BaobabDocument> T toDocument(Class<T> type, AutomationRun run, boolean detail, Long pendingDeliveries) {
            // Run contents can hold customer data; only operators see them, as in the automation API.
            boolean operator = AutomationAuthorization.operates();
            var values = new LinkedHashMap<String, Object>();
            values.put("workflow", run.definition.name());
            values.put("version", run.definition.version());
            values.put("state", run.state.name());
            values.put("node", run.node);
            values.put("control", run.control.name());
            values.put("reason", run.reason);
            values.put("instance_key", run.instanceKey);
            values.put("reference_type", run.referenceType);
            values.put("reference_id", run.referenceId);
            values.put("parent_run", run.parentRun);
            values.put("root_run", run.rootRun);
            values.put("actor", run.actor);
            values.put("revision", run.revision);
            values.put("input", operator ? text(run.input) : null);
            values.put("data", operator ? text(run.data) : null);
            values.put("outputs", operator ? text(run.outputs) : null);
            values.put("checkpoint", operator ? text(run.checkpoint) : null);
            values.put("resource", run.resource);
            values.put("pending_deliveries", pendingDeliveries);
            if (detail) {
                values.put("definition", text(run.definition));
                values.put("history", text(run.history));
                values.put("attempts", text(run.attempts));
                // Evidence and delivery payloads can hold customer data; readers see that they exist, not what they hold.
                values.put("evidence", operator ? text(run.evidence) : null);
                values.put("deliveries", text(operator ? run.deliveries : run.deliveries.stream().map(d -> new AutomationRun.Delivery(
                        d.id(), d.destination(), Map.of(), d.state(), d.attempts(), d.retryAt(), d.owner(), d.leaseUntil())).toList()));
            }
            values.values().removeIf(Objects::isNull);
            T document = document(type, run.id, UUID.fromString(run.id), values);
            document.setOwner(run.actor);
            document.setCreatedBy(run.actor);
            document.setCreatedAt(Instant.parse(run.createdAt));
            document.setModifiedAt(Instant.parse(run.updatedAt));
            document.setVersion(run.revision);
            return document;
        }

        private static String column(AutomationRun run, String column) {
            return switch (column) {
                case "workflow" -> run.definition.name();
                case "version" -> run.definition.version();
                case "state" -> run.state.name();
                case "control" -> run.control.name();
                case "node" -> run.node;
                case "actor" -> run.actor;
                case "instance_key" -> run.instanceKey;
                case "parent_run" -> run.parentRun;
                case "root_run" -> run.rootRun;
                case "reference_type" -> run.referenceType;
                case "reference_id" -> run.referenceId;
                default -> null;
            };
        }
    }

    static final class BotAdapter extends ReadOnlyAdapter {
        private static final Set<String> FILTERS = Set.of("name", "bot", "workflow", "version", "runtime", "principal", "app");
        private final AutomationBots bots;

        BotAdapter(AutomationBots bots, ObjectMapper mapper) {
            super(mapper);
            this.bots = bots;
        }

        @Override public String key() { return "automation-bots"; }

        @Override
        public <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> type, String name) {
            return rows().stream().filter(bot -> bot.get("bot").equals(name)).findFirst().map(bot -> toDocument(type, bot));
        }

        @Override
        public <T extends BaobabDocument> List<T> getList(BResourceDefinition definition, Class<T> type, List<FilterCriterion> filters, int limit, int offset) {
            var columns = equalities(filters, FILTERS);
            if (columns.containsKey("name")) columns.put("bot", columns.remove("name"));
            return rows().stream()
                    .filter(bot -> columns.entrySet().stream().allMatch(c -> c.getValue().equals(String.valueOf(bot.get(c.getKey())))))
                    .skip(Math.max(offset, 0)).limit(Math.min(Math.max(limit, 1), LIST_LIMIT))
                    .map(bot -> toDocument(type, bot)).toList();
        }

        private List<Map<String, Object>> rows() {
            return bots.all().stream().map(bot -> {
                var values = new LinkedHashMap<String, Object>();
                values.put("bot", bot.key());
                values.put("workflow", bot.name());
                values.put("version", bot.version());
                values.put("title", bot.title());
                values.put("app", bot.app().isEmpty() ? null : bot.app());
                values.put("description", bot.description());
                values.put("documents", bot.documents().isEmpty() ? null : String.join(", ", bot.documents()));
                values.put("triggers", bot.triggers());
                values.put("runtime", bot.runtime());
                values.put("principal", bot.principal());
                values.put("steps", bot.steps());
                values.put("start_roles", bot.startRoles().isEmpty() ? null : String.join(", ", bot.startRoles()));
                values.put("definition", text(bot.definition()));
                values.values().removeIf(Objects::isNull);
                return (Map<String, Object>) values;
            }).toList();
        }

        private <T extends BaobabDocument> T toDocument(Class<T> type, Map<String, Object> bot) {
            String name = String.valueOf(bot.get("bot"));
            return document(type, name, UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), bot);
        }
    }
}
