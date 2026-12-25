package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.*;
import com.baobab.core.persistence.FilterCriterion;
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
    private final BaobabRecordAccess access;
    private final BaobabFieldPolicies policies;
    private final BaobabDocumentPayloadNormalizer normalizer;
    private final TransactionTemplate transactions;
    private final com.baobab.core.metadata.BResourceRegistry registry;
    private final com.baobab.server.secrets.SecretFields secretFields;
    private final com.baobab.server.runtime.BaobabRuntimeModeGuard runtimeModeGuard;

    public AuthorizedDocumentWriter(DocumentService<BaobabDocument> documents, BaobabSecurityService security,
            BaobabRecordAccess access, BaobabFieldPolicies policies, BaobabDocumentPayloadNormalizer normalizer,
            PlatformTransactionManager manager, com.baobab.core.metadata.BResourceRegistry registry,
            com.baobab.server.secrets.SecretFields secretFields,
            com.baobab.server.runtime.BaobabRuntimeModeGuard runtimeModeGuard) {
        this.documents = documents; this.security = security; this.access = access;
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
        // Table rows carry their record's permissions but not its record limits, so they are reached only through it.
        if (registry.isTableRows(type))
            throw new BaobabPermissionDeniedException("Rows of " + type + " are read and changed through the record they belong to.");
        if (!"READ".equals(action)) requireClientMutation(type);
        // Reading and changing are also possible for someone a record is shared with; each record is checked when it is found.
        boolean allowed = BaobabRecordAccess.READ.equals(action) || BaobabRecordAccess.WRITE.equals(action)
                ? access.canReach(type, action) : security.hasDocumentPermission(type, action);
        if (!allowed) throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT) + " " + type);
    }
    /** Whether the user may read any record of this type, by role or because one is shared with them. */
    public boolean canRead(String type) { return access.canReach(type, BaobabRecordAccess.READ); }

    public void requireClientMutation(String type) {
        if (registry.getRequired(type).readOnly())
            throw new BaobabPermissionDeniedException(type + " is managed by server code and is read-only through this API");
    }
    public List<FilterCriterion> conditions(String type) { return conditions(type, List.of()); }

    /** The conditions that keep a list within the records the user may see; see {@link BaobabRecordAccess}. */
    public List<FilterCriterion> conditions(String type, List<FilterCriterion> requested) {
        return access.conditions(type, BaobabRecordAccess.READ, requested);
    }

    /** A record the user may see. One out of reach is treated as missing, so its existence is not revealed. */
    public Optional<BaobabDocument> find(String type, String key) {
        return find(type, key, BaobabRecordAccess.READ);
    }

    private Optional<BaobabDocument> find(String type, String key, String action) {
        var found = documents.getDocument(type, key).filter(record -> access.within(type, action, record));
        found.ifPresent(record -> com.baobab.core.audit.AuditExecutionContext.target(type, record));
        return found;
    }

    /** A record the user's role and scopes reach, for actions a share never allows, such as deleting it or calling its methods. */
    public BaobabDocument requireDirect(String type, String key) {
        return require(type, key, BaobabRecordAccess.DIRECT, "This " + type + " is shared with you, so you can open it but not do this.");
    }

    private BaobabDocument require(String type, String key, String action, String refusal) {
        var found = find(type, key, action);
        if (found.isPresent()) return found.get();
        if (access.canReach(type, BaobabRecordAccess.READ) && find(type, key).isPresent()) throw new BaobabPermissionDeniedException(refusal);
        throw new BaobabNotFoundException(type, key);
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

    /** The longest text any one field may hold, in characters; files belong in attachments. */
    static final int MAX_TEXT = 1_000_000;

    private static void requireTextWithinLimit(String type, Map<String, Object> input) {
        input.forEach((field, value) -> {
            if (value instanceof CharSequence text && text.length() > MAX_TEXT)
                throw new BaobabValidationException(field + " is longer than " + MAX_TEXT + " characters. Attach a file instead.");
            if (value instanceof CharSequence text && text.toString().indexOf('\u0000') >= 0)
                throw new BaobabValidationException(field + " contains a null character, which cannot be stored.");
            if (value instanceof java.util.Collection<?> rows) rows.forEach(row -> {
                if (row instanceof Map<?, ?> cells) cells.forEach((cell, inner) -> {
                    if (inner instanceof CharSequence text && text.length() > MAX_TEXT)
                        throw new BaobabValidationException(field + "." + cell + " is longer than " + MAX_TEXT + " characters. Attach a file instead.");
                });
            });
        });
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
                doc = require(type, key, BaobabRecordAccess.WRITE, "You can open this " + type + " but not change it.");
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
            requireTextWithinLimit(type, accepted);
            accepted.keySet().removeAll(OWNED);
            accepted.keySet().removeAll(policies.protectedFields(type));
            if (key != null || single) { accepted.remove("id"); accepted.remove("name"); }
            // Document status changes only through the server's own submit and cancel code, never a plain update, so an
            // app that treats a submitted record as approved cannot be fooled by a client.
            accepted.remove("docstatus");
            if (create) {
                // A new record never takes a client's id or document status, and never reuses an existing name.
                accepted.remove("id"); accepted.remove("docstatus");
                Object name = accepted.get("name");
                if (name != null && !name.toString().isBlank() && documents.getDocument(type, name.toString()).isPresent())
                    throw new BaobabConflictException(type + " " + name + " already exists; change it instead.");
            }
            if (!create) keepUnseenRowValues(type, documents.toDocumentMap(type, doc), accepted);
            secretFields.resolve(type, accepted, create ? Map.of() : documents.toDocumentMap(type, doc));
            var normalized = normalizer.normalize(type, accepted, doc.getId(), draftId);
            documents.applyInput(type, doc, normalized);
            BaobabDocument saved = create ? documents.insert(type, doc) : documents.save(doc);
            if (!access.within(type, create ? BaobabRecordAccess.DIRECT : BaobabRecordAccess.WRITE, saved))
                throw new BaobabPermissionDeniedException("This " + type + " would be outside the records you may work with.");
            return saved;
        });
    }

    /**
     * Saving a table replaces its rows, and a person only sends back what they were shown. Values a field policy hides
     * or masks in a row they keep (same id) are put back from the stored row, so saving never erases what the saver
     * could not see. Secret cells keep their own handling.
     */
    @SuppressWarnings("unchecked")
    void keepUnseenRowValues(String type, Map<String, Object> stored, Map<String, Object> accepted) {
        if (accepted.values().stream().noneMatch(value -> value instanceof java.util.Collection<?>)) return;
        // Compared in the same JSON form both ways, so only what a policy changed counts as unseen.
        Map<String, Object> plain = com.baobab.core.utils.BaobabJsonUtils.toMap(com.baobab.core.utils.BaobabJsonUtils.toJson(stored));
        Map<String, Object> seen = policies.beforeResponse(type,
                com.baobab.core.utils.BaobabJsonUtils.toMap(com.baobab.core.utils.BaobabJsonUtils.toJson(stored)));
        accepted.forEach((field, value) -> {
            if (!(value instanceof java.util.Collection<?> incoming) || !(stored.get(field) instanceof java.util.Collection<?> storedRows)) return;
            Map<String, Map<String, Object>> originals = rowsById(storedRows);
            Map<String, Map<String, Object>> plainRows = rowsById(plain.get(field) instanceof java.util.Collection<?> rows ? rows : List.of());
            Map<String, Map<String, Object>> seenRows = rowsById(seen.get(field) instanceof java.util.Collection<?> rows ? rows : List.of());
            for (Object row : incoming) {
                if (!(row instanceof Map<?, ?> cells)) continue;
                String id = rowId((Map<String, Object>) cells);
                Map<String, Object> original = id == null ? null : originals.get(id);
                Map<String, Object> before = id == null ? null : plainRows.get(id);
                if (original == null || before == null) continue;
                Map<String, Object> shown = seenRows.getOrDefault(id, Map.of());
                before.forEach((cell, storedValue) -> {
                    Object visible = shown.get(cell);
                    boolean secret = visible instanceof Map<?, ?> masked && masked.containsKey("isSet");
                    if (!secret && (!shown.containsKey(cell) || !java.util.Objects.equals(visible, storedValue)))
                        ((Map<String, Object>) cells).put(cell, original.get(cell));
                });
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> rowsById(java.util.Collection<?> rows) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> cells) {
                String id = rowId((Map<String, Object>) cells);
                if (id != null) byId.put(id, (Map<String, Object>) cells);
            }
        }
        return byId;
    }

    private static String rowId(Map<String, Object> row) {
        Object id = row.get("id") != null ? row.get("id") : row.get("name");
        return id == null || id.toString().isBlank() ? null : id.toString();
    }
}
