package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.*;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.*;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.*;

/** The request and import write boundary. Services remain trusted application code. */
@Service
public class AuthorizedDocumentWriter {
    private static final Set<String> OWNED = Set.of("tenant_id", "owner", "created_by", "created_at", "modified_by", "modified_at", "version");
    private final DocumentService<BaobabDocument> documents;
    private final BaobabSecurityService security;
    private final BaobabRecordScopes scopes;
    private final BaobabFieldPolicies policies;
    private final BaobabDocumentPayloadNormalizer normalizer;
    private final TransactionTemplate transactions;
    private final com.baobab.core.metadata.BResourceRegistry registry;
    private final com.baobab.server.secrets.SecretFields secretFields;
    private final com.baobab.server.runtime.BaobabRuntimeModeGuard runtimeModeGuard;

    public AuthorizedDocumentWriter(DocumentService<BaobabDocument> documents, BaobabSecurityService security,
            BaobabRecordScopes scopes, BaobabFieldPolicies policies, BaobabDocumentPayloadNormalizer normalizer,
            PlatformTransactionManager manager, com.baobab.core.metadata.BResourceRegistry registry,
            com.baobab.server.secrets.SecretFields secretFields,
            com.baobab.server.runtime.BaobabRuntimeModeGuard runtimeModeGuard) {
        this.documents = documents; this.security = security; this.scopes = scopes;
        this.policies = policies; this.normalizer = normalizer; this.transactions = new TransactionTemplate(manager);
        this.registry = registry; this.secretFields = secretFields; this.runtimeModeGuard = runtimeModeGuard;
    }

    /**
     * A core document's client script ships with the framework, so like the core document itself it changes only when
     * core authoring is allowed (contributor mode). The form builder applies the same rule.
     */
    public void requireClientScriptEditable(Object targetDocumentType) {
        if (targetDocumentType == null) return;
        registry.find(targetDocumentType.toString())
                .filter(com.baobab.core.metadata.BResourceDefinition::coreDocument)
                .ifPresent(core -> runtimeModeGuard.requireCoreDocumentAuthoringAllowed());
    }

    /** The same check for a stored Client Script record, before it is changed or deleted. */
    public void requireClientScriptEditable(String type, BaobabDocument document) {
        if (!com.baobab.core.utils.BaobabConstants.Resources.CLIENT_SCRIPT.equals(type) || document == null) return;
        requireClientScriptEditable(documents.toDocumentMap(type, document)
                .get(com.baobab.core.utils.BaobabConstants.ClientScriptFields.DOCUMENT_TYPE));
    }
    public void require(String type, String action) {
        if (!"READ".equals(action)) requireClientMutation(type);
        if (!security.hasDocumentPermission(type, action)) throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT) + " " + type);
    }
    public void requireClientMutation(String type) {
        if (registry.getRequired(type).readOnly())
            throw new BaobabPermissionDeniedException(type + " is managed by server code and is read-only through this API");
    }
    public List<FilterCriterion> conditions(String type) { return conditions(type, List.of()); }

    /**
     * The conditions that keep a list within the records the user may see. Versions follow the records they describe:
     * a list {@code requested} for one record needs access to that record; any other shows only the history of types
     * the user may read without a record scope, because a scope cannot be applied to another table's rows.
     */
    public List<FilterCriterion> conditions(String type, List<FilterCriterion> requested) {
        List<FilterCriterion> own = scopes.conditions(type);
        if (!BaobabConstants.Resources.VERSION.equals(type) || isSystem()) return own;
        Object sourceType = equalTo(requested, BaobabConstants.VersionFields.REFERENCE_TYPE);
        Object sourceId = equalTo(requested, BaobabConstants.VersionFields.REFERENCE_ID);
        if (sourceType != null && sourceId != null && canSeeSource(sourceType.toString(), sourceId.toString())) return own;
        var types = registry.listAll();
        List<String> open = types.stream().map(com.baobab.core.metadata.BResourceDefinition::resourceName)
                .filter(name -> security.hasDocumentPermission(name, "READ") && scopes.conditions(name).isEmpty()).toList();
        if (open.size() == types.size()) return own;
        var conditions = new ArrayList<>(own);
        conditions.add(new FilterCriterion(BaobabConstants.VersionFields.REFERENCE_TYPE, SqlFilterOperator.IN, open));
        return conditions;
    }

    private boolean canSeeSource(String type, String id) {
        if (!security.hasDocumentPermission(type, "READ")) return false;
        // The history of a deleted record stays readable where no scope limits its type.
        return registry.find(type).isEmpty() || scopes.conditions(type).isEmpty()
                || find(type, id).filter(record -> record.getId() != null && record.getId().toString().equalsIgnoreCase(id)).isPresent();
    }

    private static Object equalTo(List<FilterCriterion> filters, String field) {
        return filters.stream().filter(filter -> filter.field().equals(field) && filter.operator() == SqlFilterOperator.EQ)
                .map(FilterCriterion::value).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static boolean isSystem() {
        return TenantContext.current().map(TenantExecution::systemMode).orElse(false);
    }

    public Optional<BaobabDocument> find(String type, String key) {
        var found = documents.getDocument(type, key);
        var filters = new ArrayList<>(scopes.conditions(type));
        if (found.isEmpty()) return found;
        if (!filters.isEmpty()) {
            filters.add(new FilterCriterion("name", SqlFilterOperator.EQ, found.get().getName()));
            if (documents.getList(type, filters, 1, 0).isEmpty()) return Optional.empty();
        }
        if (BaobabConstants.Resources.VERSION.equals(type) && !isSystem()
                && !canSeeSource(String.valueOf(found.get().fieldValue(BaobabConstants.VersionFields.REFERENCE_TYPE)),
                        String.valueOf(found.get().fieldValue(BaobabConstants.VersionFields.REFERENCE_ID)))) return Optional.empty();
        com.baobab.core.audit.AuditExecutionContext.target(type,found.get());
        return found;
    }
    /** Small, scoped and field-filtered examples for import templates. */
    public List<Map<String, Object>> examples(String type, int limit) {
        require(type, "READ");
        return documents.getList(type, conditions(type), Math.min(limit, 3), 0).stream()
                .map(document -> policies.beforeResponse(type,
                        new LinkedHashMap<>(documents.toDocumentMap(type, document))))
                .toList();
    }

    /** Whether {@code type} is a single document type: one record, named after the type. */
    public boolean isSingle(String type) {
        return registry.find(type).map(com.baobab.core.metadata.BResourceDefinition::single).orElse(false);
    }

    public BaobabDocument write(String type, String key, Map<String, Object> input, String draftId) {
        require(type, key == null ? "CREATE" : "WRITE");
        return transactions.execute(status -> {
            BaobabDocument doc;
            boolean single = isSingle(type);
            // A single document is created by its first save, through either call.
            boolean create = key == null || (single && type.equals(key) && find(type, key).isEmpty());
            if (single && key == null && find(type, type).isPresent())
                throw new BaobabConflictException(type + " already exists; change it instead.");
            if (create) {
                var fresh = new GenericDocument(); fresh.setResourceType(type); doc = fresh;
            } else {
                doc = find(type, key).orElseThrow(() -> new BaobabNotFoundException(type, key));
                Object expected = input.get("version");
                if (expected != null && !expected.toString().isBlank()) {
                    long sent;
                    try { sent = Long.parseLong(expected.toString().trim()); }
                    catch (NumberFormatException e) { throw new BaobabValidationException("version must be a whole number"); }
                    if (sent != (doc.getVersion() == null ? 0L : doc.getVersion()))
                        throw new BaobabConflictException(type + " was changed since it was loaded. Reload and try again.");
                }
            }
            if (com.baobab.core.utils.BaobabConstants.Resources.CLIENT_SCRIPT.equals(type)) {
                if (!create) requireClientScriptEditable(type, doc);
                requireClientScriptEditable(input.get(com.baobab.core.utils.BaobabConstants.ClientScriptFields.DOCUMENT_TYPE));
            }
            var accepted = new LinkedHashMap<>(input);
            accepted.keySet().removeAll(OWNED);
            accepted.keySet().removeAll(policies.protectedFields(type));
            if (key != null || single) { accepted.remove("id"); accepted.remove("name"); }
            secretFields.resolve(type, accepted, create ? Map.of() : documents.toDocumentMap(type, doc));
            var normalized = normalizer.normalize(type, accepted, doc.getId(), draftId);
            documents.hydrateDocument(type, doc, normalized);
            BaobabDocument saved = create ? documents.insert(type, doc) : documents.save(doc);
            var conditions = scopes.conditions(type);
            if (!conditions.isEmpty() && !BaobabRecordScopes.matches(conditions, documents.toDocumentMap(type, saved)))
                throw new BaobabPermissionDeniedException("This " + type + " would be outside the records you may work with.");
            return saved;
        });
    }
}
