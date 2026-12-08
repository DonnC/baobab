package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.*;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.*;
import com.baobab.core.service.DocumentService;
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

    public AuthorizedDocumentWriter(DocumentService<BaobabDocument> documents, BaobabSecurityService security,
            BaobabRecordScopes scopes, BaobabFieldPolicies policies, BaobabDocumentPayloadNormalizer normalizer,
            PlatformTransactionManager manager, com.baobab.core.metadata.BResourceRegistry registry,
            com.baobab.server.secrets.SecretFields secretFields) {
        this.documents = documents; this.security = security; this.scopes = scopes;
        this.policies = policies; this.normalizer = normalizer; this.transactions = new TransactionTemplate(manager);
        this.registry = registry; this.secretFields = secretFields;
    }
    public void require(String type, String action) {
        if (!"READ".equals(action)) requireClientMutation(type);
        if (!security.hasDocumentPermission(type, action)) throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT) + " " + type);
    }
    public void requireClientMutation(String type) {
        if (registry.getRequired(type).readOnly())
            throw new BaobabPermissionDeniedException(type + " is managed by server code and is read-only through this API");
    }
    public List<FilterCriterion> conditions(String type) { return scopes.conditions(type); }
    public Optional<BaobabDocument> find(String type, String key) {
        var found = documents.getDocument(type, key);
        var filters = new ArrayList<>(scopes.conditions(type));
        if (found.isEmpty()) return found;
        if (!filters.isEmpty()) {
            filters.add(new FilterCriterion("name", SqlFilterOperator.EQ, found.get().getName()));
            if (documents.getList(type, filters, 1, 0).isEmpty()) return Optional.empty();
        }
        com.baobab.core.audit.AuditExecutionContext.target(type,found.get());
        return found;
    }
    /** Small, scoped and field-filtered examples for import templates. */
    public List<Map<String, Object>> examples(String type, int limit) {
        require(type, "READ");
        return documents.getList(type, scopes.conditions(type), Math.min(limit, 3), 0).stream()
                .map(document -> policies.beforeResponse(type,
                        new LinkedHashMap<>(documents.toDocumentMap(type, document))))
                .toList();
    }

    public BaobabDocument write(String type, String key, Map<String, Object> input, String draftId) {
        require(type, key == null ? "CREATE" : "WRITE");
        return transactions.execute(status -> {
            BaobabDocument doc;
            if (key == null) {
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
            var accepted = new LinkedHashMap<>(input);
            accepted.keySet().removeAll(OWNED);
            accepted.keySet().removeAll(policies.protectedFields(type));
            if (key != null) { accepted.remove("id"); accepted.remove("name"); }
            secretFields.resolve(type, accepted, key == null ? Map.of() : documents.toDocumentMap(type, doc));
            var normalized = normalizer.normalize(type, accepted, doc.getId(), draftId);
            documents.hydrateDocument(type, doc, normalized);
            BaobabDocument saved = key == null ? documents.insert(type, doc) : documents.save(doc);
            var conditions = scopes.conditions(type);
            if (!conditions.isEmpty() && !BaobabRecordScopes.matches(conditions, documents.toDocumentMap(type, saved)))
                throw new BaobabPermissionDeniedException("This " + type + " would be outside the records you may work with.");
            return saved;
        });
    }
}
