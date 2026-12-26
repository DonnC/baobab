package com.baobab.core.tree;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Records of a tree document type, as the current user may read them: {@code Baobab.tree("Account").children("Assets", 50, 0)}.
 * The same permissions, record scopes and shares apply as in lists. Records whose parent the user cannot read are
 * returned as top records by {@link Tree#roots}, without saying anything about the hidden parent.
 */
@Component
public class BaobabTrees {
    /** The most records one read returns. */
    public static final int MAX_PAGE = 200;

    private final BResourceRegistry registry;
    private final TreePaths paths;
    private final BaobabRecordAccess access;
    private final BaobabReadableRecords readable;
    private final BaobabSecurityService security;
    private final DocumentService<BaobabDocument> documents;

    public BaobabTrees(BResourceRegistry registry, TreePaths paths, BaobabRecordAccess access, BaobabReadableRecords readable,
            BaobabSecurityService security, DocumentService<BaobabDocument> documents) {
        this.registry = registry;
        this.paths = paths;
        this.access = access;
        this.readable = readable;
        this.security = security;
        this.documents = documents;
    }

    /** One tree document type; throws when it is not a tree or the user reads none of its records. */
    public Tree of(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        if (!definition.isTree()) {
            throw new BaobabValidationException(definition.resourceLabel() + " is not a tree.");
        }
        if (!access.canReach(documentType, BaobabRecordAccess.READ)) {
            throw new BaobabPermissionDeniedException("Not permitted to read " + documentType);
        }
        return new Tree(definition);
    }

    /** A record's place, as {@link Tree#ancestors} and {@link Tree#childCounts} describe it. */
    public record Ancestor(String id, String name) {
    }

    public final class Tree {
        private final BResourceDefinition definition;
        private final BTreeSettings settings;

        private Tree(BResourceDefinition definition) {
            this.definition = definition;
            this.settings = definition.tree();
        }

        /** Records with no parent, and records whose parent the user cannot read. */
        public List<BaobabDocument> roots(int limit, int offset) {
            List<FilterCriterion> top = List.of(new FilterCriterion(settings.parentField(), SqlFilterOperator.EQ, null));
            List<BaobabDocument> found = new ArrayList<>(list(top, limit, offset));
            if (found.size() < page(limit) && !readsAll()) {
                found.addAll(underHiddenRecords(page(limit) - found.size()));
            }
            return found;
        }

        /** The records directly under {@code parent} (a name or id), in the tree's order. */
        public List<BaobabDocument> children(String parent, int limit, int offset) {
            UUID parentId = require(parent).id();
            return list(List.of(new FilterCriterion(settings.parentField(), SqlFilterOperator.EQ, parentId)), limit, offset);
        }

        /** Every record under {@code ancestor}, at any level, in the tree's order. */
        public List<BaobabDocument> descendants(String ancestor, int limit, int offset) {
            require(ancestor);
            return list(List.of(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.DESCENDANT_OF, ancestor)), limit, offset);
        }

        /** The readable records above {@code name}, top first. Hidden ones are left out, never named. */
        public List<Ancestor> ancestors(String name) {
            TreePaths.Node node = require(name);
            List<UUID> ids = node.ancestorIds();
            if (ids.isEmpty()) return List.of();
            List<FilterCriterion> filters = new ArrayList<>(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN, ids)));
            filters.addAll(access.conditions(definition.resourceName(), BaobabRecordAccess.READ, filters));
            Map<UUID, Ancestor> found = new LinkedHashMap<>();
            for (BaobabDocument document : documents.getList(definition.resourceName(), filters, ids.size(), 0)) {
                found.put(BaobabUuidUtils.toUuid(document.getId()), new Ancestor(String.valueOf(document.getId()), document.getName()));
            }
            return ids.stream().filter(found::containsKey).map(found::get).toList();
        }

        /**
         * The readable records above each of these names, top first, in a few reads whatever the number of names:
         * hidden ancestors are left out, never named, and names that are not readable are left out.
         */
        public Map<String, List<Ancestor>> paths(Collection<String> names) {
            String tenant = definition.tenantScoped() ? TenantContext.requireTenantId() : null;
            List<TreePaths.Node> nodes = paths.locateAll(definition, tenant, names.stream().distinct().limit(MAX_PAGE).toList());
            java.util.Set<UUID> wanted = new java.util.LinkedHashSet<>();
            nodes.forEach(node -> { wanted.add(node.id()); wanted.addAll(node.ancestorIds()); });
            Map<UUID, Ancestor> visible = new LinkedHashMap<>();
            List<UUID> ids = new ArrayList<>(wanted);
            for (int from = 0; from < ids.size(); from += MAX_PAGE) {
                List<UUID> chunk = ids.subList(from, Math.min(ids.size(), from + MAX_PAGE));
                List<FilterCriterion> filters = new ArrayList<>(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN, chunk)));
                filters.addAll(access.conditions(definition.resourceName(), BaobabRecordAccess.READ, filters));
                for (BaobabDocument document : documents.getList(definition.resourceName(), filters, chunk.size(), 0)) {
                    visible.put(BaobabUuidUtils.toUuid(document.getId()), new Ancestor(String.valueOf(document.getId()), document.getName()));
                }
            }
            Map<String, List<Ancestor>> result = new LinkedHashMap<>();
            for (TreePaths.Node node : nodes) {
                if (!visible.containsKey(node.id())) continue;
                result.put(node.name(), node.ancestorIds().stream().filter(visible::containsKey).map(visible::get).toList());
            }
            return result;
        }

        /**
         * Sets every record's place again from its parent, in the background, for when parents were changed outside
         * Baobab. Needs permission to design the document type.
         */
        public void rebuild() {
            if (!security.canDesign(definition.resourceName())) {
                throw new BaobabPermissionDeniedException("Not permitted to rebuild " + definition.resourceLabel());
            }
            paths.rebuild(definition);
        }

        /** How many readable records sit directly under each of these ids, counting up to 101; records with none are left out. */
        public Map<String, Long> childCounts(Collection<String> ids) {
            List<UUID> parents = ids.stream().map(BaobabUuidUtils::parseUuid).flatMap(java.util.Optional::stream).distinct()
                    .limit(MAX_PAGE).toList();
            String sql = null;
            List<Object> parameters = List.of();
            if (!readsAll()) {
                ListQueryPlan plan = readable.of(definition.resourceName()).ids();
                sql = plan.sql();
                parameters = plan.parameters();
            }
            Map<String, Long> counts = new LinkedHashMap<>();
            paths.childCounts(definition, parents, sql, parameters).forEach((id, count) -> counts.put(id.toString(), count));
            return counts;
        }

        /** Whether {@code name} sits under {@code ancestor}, at any level. */
        public boolean isUnder(String name, String ancestor) {
            TreePaths.Node node = require(name);
            TreePaths.Node above = require(ancestor);
            return node.path().startsWith(above.below());
        }

        /**
         * Moves {@code name} under {@code newParent}, or to the top when it is null: an ordinary save of the parent
         * field, as the current user, so permissions, hooks, version history and workflows apply.
         */
        public BaobabDocument move(String name, String newParent) {
            BaobabDocument record = documents.getDocument(definition.resourceName(), name)
                    .orElseThrow(() -> new BaobabNotFoundException(definition.resourceLabel(), name));
            if (!security.hasDocumentPermission(definition.resourceName(), BaobabRecordAccess.WRITE)
                    || !access.conditions(definition.resourceName(), BaobabRecordAccess.WRITE).isEmpty()
                    && list(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.EQ, record.getId())), 1, 0).isEmpty()) {
                throw new BaobabPermissionDeniedException("Not permitted to change " + definition.resourceName());
            }
            Object parentId = newParent == null ? null : require(newParent).id().toString();
            Map<String, Object> change = new java.util.HashMap<>();
            change.put(settings.parentField(), parentId);
            return documents.save(documents.applyInput(definition.resourceName(), record, change));
        }

        private TreePaths.Node require(String nameOrId) {
            String tenant = definition.tenantScoped() ? TenantContext.requireTenantId() : null;
            TreePaths.Node node = paths.locate(definition, tenant, nameOrId)
                    .orElseThrow(() -> new BaobabNotFoundException(definition.resourceLabel(), nameOrId));
            List<FilterCriterion> filters = new ArrayList<>(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.EQ, node.id())));
            filters.addAll(access.conditions(definition.resourceName(), BaobabRecordAccess.READ, filters));
            if (documents.getList(definition.resourceName(), filters, 1, 0).isEmpty()) {
                throw new BaobabNotFoundException(definition.resourceLabel(), nameOrId);
            }
            return node;
        }

        private List<BaobabDocument> list(List<FilterCriterion> conditions, int limit, int offset) {
            List<FilterCriterion> filters = new ArrayList<>(conditions);
            filters.addAll(access.conditions(definition.resourceName(), BaobabRecordAccess.READ, filters));
            return documents.getList(definition.resourceName(), filters, order(), page(limit), Math.max(0, offset));
        }

        /**
         * Readable records whose parent the user cannot read, up to {@code limit} (at most {@value #MAX_PAGE}): a tree
         * view shows them as top records. Empty when the user reads every record.
         */
        public List<BaobabDocument> underHiddenRecords(int limit) {
            return readsAll() ? List.of() : orphans(page(limit));
        }

        /** Readable records whose parent is hidden from the user, in one query, as extra top records. */
        private List<BaobabDocument> orphans(int limit) {
            ListQueryPlan plan = readable.of(definition.resourceName()).ids();
            List<UUID> ids = paths.underHidden(definition, plan.sql(), plan.parameters(), BTreeSettings.childOrderColumn(definition), limit);
            if (ids.isEmpty()) return List.of();
            return list(List.of(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.IN, ids)), ids.size(), 0);
        }

        private boolean readsAll() {
            return access.conditions(definition.resourceName(), BaobabRecordAccess.READ).isEmpty()
                    && security.hasDocumentPermission(definition.resourceName(), BaobabRecordAccess.READ);
        }

        private ListOrder order() {
            return ListOrder.ascending(BTreeSettings.childOrderColumn(definition));
        }
    }

    private static int page(int limit) {
        return Math.max(1, Math.min(limit <= 0 ? 50 : limit, MAX_PAGE));
    }
}
