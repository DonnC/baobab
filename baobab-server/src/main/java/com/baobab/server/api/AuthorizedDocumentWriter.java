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

    /**
     * A record the user may run {@code action} on, such as a document method's approve: by role, as
     * {@link #requireDirect}, or through a relation to this record that allows it at the record's current stage.
     * Someone who can open the record but not do this is refused; a record out of their reach is missing.
     */
    public BaobabDocument requireAction(String type, String key, String action) {
        if (security.hasDocumentPermission(type, action)) return requireDirect(type, key);
        BaobabDocument record = find(type, key).orElseThrow(() -> new BaobabNotFoundException(type, key));
        if (access.relationAllows(type, action, record)) return record;
        throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT) + " this " + type + ".");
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
            keepUnseenRowValues(type, create ? Map.of() : documents.toDocumentMap(type, doc), accepted);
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
     * Saving a table replaces its rows, and a person only sends back what they were shown. So that saving never erases
     * or changes what the saver could not see:
     * <ul>
     *   <li>rows a field policy hid from them stay as stored, and a row id they could not see cannot be sent;</li>
     *   <li>in rows they keep (same id), cells a policy hid or masked are put back from the stored row;</li>
     *   <li>cells a policy hides cannot be set in new rows either, and an id from elsewhere starts a new row;</li>
     *   <li>one id may appear only once.</li>
     * </ul>
     * Secret cells keep their own handling.
     */
    @SuppressWarnings("unchecked")
    void keepUnseenRowValues(String type, Map<String, Object> stored, Map<String, Object> accepted) {
        Map<String, String> tables = tableFields(type);
        if (tables.keySet().stream().noneMatch(accepted::containsKey)) return;
        // Compared in the same JSON form both ways, so only what a policy changed counts as unseen.
        Map<String, Object> plain = com.baobab.core.utils.BaobabJsonUtils.toMap(com.baobab.core.utils.BaobabJsonUtils.toJson(stored));
        Map<String, Object> seen = policies.beforeResponse(type,
                com.baobab.core.utils.BaobabJsonUtils.toMap(com.baobab.core.utils.BaobabJsonUtils.toJson(stored)));
        tables.forEach((field, childType) -> {
            if (!accepted.containsKey(field)) return;
            Object value = accepted.get(field);
            // Clearing a table is sending it empty: rows the saver could not see still stay.
            java.util.Collection<?> incoming = value == null ? List.of() : value instanceof java.util.Collection<?> rows ? rows : null;
            if (incoming == null) return;
            accepted.put(field, mergeRows(childType, incoming, collection(stored.get(field)), collection(plain.get(field)),
                    collection(seen.get(field)), hiddenRowCells(type, field)));
        });
    }

    /**
     * One table's rows as they will be saved: what the saver sent, plus everything they were not shown. Nested tables in
     * kept rows go through the same rules.
     */
    @SuppressWarnings("unchecked")
    private List<Object> mergeRows(String rowType, java.util.Collection<?> incoming, java.util.Collection<?> storedRows,
                                   java.util.Collection<?> plainRows, java.util.Collection<?> seenRows, Set<String> hiddenCells) {
        Map<String, Map<String, Object>> originals = rowsById(storedRows);
        Map<String, Map<String, Object>> befores = rowsById(plainRows);
        Map<String, Map<String, Object>> shownRows = rowsById(seenRows);
        Map<String, String> nested = tableFields(rowType);
        Set<String> ids = new HashSet<>();
        List<Object> kept = new ArrayList<>();
        for (Object row : incoming) {
            if (!(row instanceof Map<?, ?> raw)) { kept.add(row); continue; }
            Map<String, Object> cells = new LinkedHashMap<>((Map<String, Object>) raw);
            // Rows are stored one level deep: rows inside a row would not be kept, so they are refused, not dropped.
            nested.forEach((inner, innerType) -> {
                if (cells.get(inner) instanceof java.util.Collection<?> innerRows && !innerRows.isEmpty())
                    throw new BaobabValidationException("Rows of " + rowType + " cannot hold rows in " + inner
                            + ": a table inside table rows is not supported yet, so they would not be kept.");
            });
            String id = rowId(cells);
            if (id != null && !ids.add(id)) throw new BaobabValidationException("The row " + id + " is sent twice.");
            Map<String, Object> original = id == null ? null : originals.get(id);
            if (original != null && !shownRows.containsKey(id)) continue; // a row they could not see stays as stored, below
            if (original == null) {
                // A new row: an id from another record or table starts fresh, and hidden cells cannot be set.
                cells.remove("id"); cells.remove("name");
                cells.keySet().removeAll(hiddenCells);
                nested.forEach((field, childType) -> { if (cells.get(field) instanceof java.util.Collection<?> rows)
                    cells.put(field, mergeRows(childType, rows, List.of(), List.of(), List.of(), Set.of())); });
                kept.add(cells);
                continue;
            }
            Map<String, Object> before = befores.getOrDefault(id, Map.of());
            Map<String, Object> shown = shownRows.get(id);
            hiddenCells.forEach(cell -> { if (!shown.containsKey(cell)) { cells.remove(cell); if (original.containsKey(cell)) cells.put(cell, original.get(cell)); } });
            before.forEach((cell, storedValue) -> {
                if (nested.containsKey(cell)) return;
                Object visible = shown.get(cell);
                boolean secret = visible instanceof Map<?, ?> masked && masked.containsKey("isSet");
                if (!secret && (!shown.containsKey(cell) || !java.util.Objects.equals(visible, storedValue))) cells.put(cell, original.get(cell));
            });
            nested.forEach((field, childType) -> {
                // Nothing stored to compare with: what was sent is saved as sent, never replaced by a missing value.
                if (!original.containsKey(field)) return;
                if (!cells.containsKey(field) || !shown.containsKey(field)) { cells.put(field, original.get(field)); return; }
                Object value = cells.get(field);
                java.util.Collection<?> rows = value == null ? List.of() : value instanceof java.util.Collection<?> list ? list : null;
                if (rows != null) cells.put(field, mergeRows(childType, rows, collection(original.get(field)), collection(before.get(field)),
                        collection(shown.get(field)), Set.of()));
            });
            kept.add(cells);
        }
        // Rows the saver was not shown are kept exactly as stored.
        originals.forEach((id, original) -> { if (!shownRows.containsKey(id)) kept.add(new LinkedHashMap<>(original)); });
        // A row they saw but left out is removed. If it holds values they were not shown, removing it would erase those
        // unseen (this is also what happens when rows are sent back without their ids), so the save is refused.
        shownRows.forEach((id, shown) -> {
            if (ids.contains(id)) return;
            Map<String, Object> before = befores.getOrDefault(id, Map.of());
            // Unseen: a cell left out of what they were shown, or shown masked (other than the Secret "set" mark: a set
            // Secret is known to be there, so its row can be removed like a record holding one can be deleted).
            boolean unseen = before.entrySet().stream().anyMatch(cell -> {
                String key = cell.getKey();
                if ("id".equals(key) || "name".equals(key) || !hasValue(cell.getValue())) return false;
                if (!shown.containsKey(key)) return true;
                Object visible = shown.get(key);
                boolean secretMark = visible instanceof Map<?, ?> mask && mask.containsKey("isSet");
                return !secretMark && !java.util.Objects.equals(visible, cell.getValue());
            });
            if (unseen) throw new BaobabValidationException("A row of " + rowType + " holds values you cannot see, so you cannot remove "
                    + "or replace it. Send each row back with its id, or ask someone who can see the whole row.");
        });
        return kept;
    }

    private static boolean hasValue(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) return false;
        if (value instanceof Number number) return number.doubleValue() != 0;
        if (value instanceof String text) return !text.isBlank();
        if (value instanceof java.util.Collection<?> list) return !list.isEmpty();
        if (value instanceof Map<?, ?> map) return !map.isEmpty();
        return true;
    }

    private Map<String, String> tableFields(String type) {
        Map<String, String> tables = new LinkedHashMap<>();
        registry.find(type).ifPresent(definition -> definition.fields().forEach(field -> {
            if (field.fieldtype() == com.baobab.core.metadata.BFieldType.TABLE && field.options() != null && !field.options().isBlank())
                tables.put(field.fieldname(), field.options().trim());
        }));
        return tables;
    }

    private static java.util.Collection<?> collection(Object value) {
        return value instanceof java.util.Collection<?> rows ? rows : List.of();
    }

    /** Cells of a table's rows that a field policy hides from the current user, found by passing a probe row through it. */
    private Set<String> hiddenRowCells(String type, String field) {
        Set<String> hidden = new HashSet<>();
        registry.find(type).flatMap(definition -> definition.fields().stream().filter(f -> f.fieldname().equals(field)).findFirst())
                .map(f -> f.options() == null ? null : f.options().trim()).flatMap(childType -> childType == null ? java.util.Optional.empty() : registry.find(childType))
                .ifPresent(child -> {
                    final String probe = "\u0000baobab-row-probe";
                    Map<String, Object> row = new LinkedHashMap<>();
                    child.fields().forEach(f -> row.put(f.fieldname(), probe));
                    row.put("id", "probe");
                    Map<String, Object> parent = new LinkedHashMap<>();
                    parent.put(field, new ArrayList<>(List.of(new LinkedHashMap<>(row))));
                    try {
                        policies.beforeResponse(type, parent);
                    } catch (RuntimeException policyNeedsRealValues) {
                        return; // such a policy is still covered row by row against stored values
                    }
                    Object after = parent.get(field);
                    // A policy that drops whole rows decides by their values; those are checked against stored rows.
                    if (!(after instanceof List<?> list) || list.isEmpty() || !(list.get(0) instanceof Map<?, ?> m)) return;
                    Map<String, Object> seenRow = (Map<String, Object>) m;
                    // A Secret cell comes back masked: it can be written, just not read, so it is not hidden.
                    row.forEach((cell, value) -> { Object seenValue = seenRow.get(cell);
                        boolean masked = seenValue instanceof Map<?, ?> mask && mask.containsKey("isSet");
                        if (!"id".equals(cell) && !masked && !probe.equals(seenValue)) hidden.add(cell); });
                });
        return hidden;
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
