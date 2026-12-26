package com.baobab.core.tree;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabUuidUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Keeps the path and level of every record of a tree type, and enforces the tree rules on every save and delete.
 * A record's path lists its ancestors' ids, root first, as {@code /id1/id2/}; a top record's path is {@code /}.
 * Everything under a record is then one indexed "starts with" match on the path, and a move rewrites only the
 * moved branch. Moves within one document type take turns on PostgreSQL, so two people moving records at once cannot
 * make a loop.
 */
@Component
public class TreePaths implements BaobabListQueryPlanner.TreeLocator<TreePaths.Node> {
    private static final Logger log = LoggerFactory.getLogger(TreePaths.class);
    /** A move rewrites its branch in one statement; a bigger branch is refused. */
    public static final int MAX_MOVED = 50_000;
    /** Children counted before a delete is refused; the message says "more than" past it. */
    private static final int COUNT_CAP = 1_000;

    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabSqlDialect dialect;

    public TreePaths(JdbcTemplate jdbc, BResourceRegistry registry, BaobabListQueryPlanner planner) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.dialect = planner.sqlDialect();
        planner.treeLocator(this);
    }

    /** One record's place in its tree. */
    public record Node(UUID id, String name, String path, int depth) implements BaobabListQueryPlanner.TreeLocator.Place {
        /** The path every record under this one starts with. */
        public String below() {
            return path + id + "/";
        }

        /** Ancestor ids, root first. */
        public List<UUID> ancestorIds() {
            List<UUID> ids = new ArrayList<>();
            for (String part : path.split("/")) {
                if (!part.isBlank()) ids.add(UUID.fromString(part));
            }
            return ids;
        }
    }

    @Override
    public Optional<Node> locate(BResourceDefinition definition, String tenantId, String nameOrId) {
        Optional<Node> node = find(definition, tenantId, nameOrId);
        if (node.isPresent() && node.get().path() == null) {
            fillMissing(definition);
            node = find(definition, tenantId, nameOrId);
        }
        return node.filter(found -> found.path() != null);
    }

    private Optional<Node> find(BResourceDefinition definition, String tenantId, String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) return Optional.empty();
        List<Object> parameters = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT id, name, ").append(BTreeSettings.PATH_COLUMN).append(", ")
                .append(BTreeSettings.DEPTH_COLUMN).append(" FROM ").append(table(definition)).append(" WHERE ");
        Optional<UUID> id = BaobabUuidUtils.parseUuid(nameOrId);
        if (id.isPresent()) {
            sql.append("(id = ? OR name = ?)");
            parameters.add(id.get());
            parameters.add(nameOrId);
        } else {
            sql.append("name = ?");
            parameters.add(nameOrId);
        }
        appendTenant(definition, tenantId, sql, parameters);
        List<Node> rows = jdbc.query(sql.toString(), (rs, row) -> new Node(BaobabUuidUtils.toUuid(rs.getObject(1)),
                rs.getString(2), rs.getString(3), rs.getInt(4)), parameters.toArray());
        return rows.stream().filter(node -> id.isPresent() && node.id().equals(id.get())).findFirst()
                .or(() -> rows.stream().findFirst());
    }

    /** Refuses a save that would break the tree: a loop, a parent that is not a group, too many levels. */
    public void beforeSave(BResourceDefinition definition, BaobabDocument document) {
        BTreeSettings tree = definition.tree();
        String tenant = tenant(definition);
        UUID own = document.getId() == null ? null : BaobabUuidUtils.parseUuid(document.getId()).orElse(null);
        Optional<UUID> parentId = parentId(document, tree);
        Node current = own == null ? null : find(definition, tenant, own.toString()).orElse(null);
        if (tree.groupField() != null && current != null && current.path() != null && !isGroup(document, tree)) {
            long children = countChildren(definition, own, tenant);
            if (children > 0) {
                throw new BaobabValidationException(label(document) + " has " + count(children)
                        + " under it, so it must stay a group. Move or delete those first.");
            }
        }
        if (parentId.isEmpty()) {
            return;
        }
        if (parentId.get().equals(own)) {
            throw new BaobabValidationException(label(document) + " cannot sit under itself.");
        }
        Node parent = locate(definition, tenant, parentId.get().toString()).orElseThrow(() ->
                new BaobabValidationException("The " + definition.resourceLabel() + " chosen as parent does not exist."));
        if (own != null && parent.path().contains("/" + own + "/")) {
            throw new BaobabValidationException(label(document) + " cannot move under " + parent.name()
                    + ", because " + parent.name() + " is under it.");
        }
        if (tree.groupField() != null && !groupValue(definition, parent)) {
            throw new BaobabValidationException(parent.name() + " is not a group, so nothing can sit under it.");
        }
        int depth = parent.depth() + 1;
        int deepestBelow = current == null || current.path() == null ? 0 : deepestBelow(definition, current, tenant) - current.depth();
        if (depth + deepestBelow > tree.depthLimit()) {
            throw new BaobabValidationException(definition.resourceLabel() + " allows " + tree.depthLimit()
                    + " levels below a top record; this would make " + (depth + deepestBelow) + ".");
        }
    }

    /** Writes the saved record's path and level, and moves its branch when its parent changed. */
    public void afterSave(BResourceDefinition definition, BaobabDocument saved) {
        BTreeSettings tree = definition.tree();
        String tenant = tenant(definition);
        UUID own = BaobabUuidUtils.toUuid(saved.getId());
        Optional<UUID> parentId = parentId(saved, tree);
        Node current = find(definition, tenant, own.toString()).orElse(null);
        boolean moving = current != null && current.path() != null;
        lock(definition, moving);
        String path = "/";
        int depth = 0;
        if (parentId.isPresent()) {
            Node parent = locate(definition, tenant, parentId.get().toString()).orElseThrow(() ->
                    new BaobabValidationException("The " + definition.resourceLabel() + " chosen as parent does not exist."));
            // Read again after taking the lock: another move may have changed it.
            if (parent.path().contains("/" + own + "/") || parent.id().equals(own)) {
                throw new BaobabValidationException(label(saved) + " cannot move under " + parent.name()
                        + ", because " + parent.name() + " is under it.");
            }
            path = parent.below();
            depth = parent.depth() + 1;
        }
        if (moving && path.equals(current.path()) && depth == current.depth()) {
            return;
        }
        if (moving) {
            moveBranch(definition, tenant, current, path, depth);
        }
        List<Object> parameters = new ArrayList<>(List.of(path, depth, own));
        StringBuilder sql = new StringBuilder("UPDATE ").append(table(definition)).append(" SET ")
                .append(BTreeSettings.PATH_COLUMN).append(" = ?, ").append(BTreeSettings.DEPTH_COLUMN).append(" = ? WHERE id = ?");
        appendTenant(definition, tenant, sql, parameters);
        jdbc.update(sql.toString(), parameters.toArray());
    }

    private void moveBranch(BResourceDefinition definition, String tenant, Node current, String path, int depth) {
        String oldBelow = current.below();
        String newBelow = path + current.id() + "/";
        List<Object> countParameters = new ArrayList<>(List.of(oldBelow + "%"));
        StringBuilder count = new StringBuilder("SELECT COUNT(*) FROM (SELECT 1 FROM ").append(table(definition))
                .append(" WHERE ").append(BTreeSettings.PATH_COLUMN).append(" LIKE ?");
        appendTenant(definition, tenant, count, countParameters);
        count.append(" LIMIT ").append(MAX_MOVED + 1).append(") moved");
        Long moved = jdbc.queryForObject(count.toString(), Long.class, countParameters.toArray());
        if (moved != null && moved > MAX_MOVED) {
            throw new BaobabValidationException(current.name() + " has more than " + String.format("%,d", MAX_MOVED)
                    + " records under it, too many to move at once.");
        }
        List<Object> parameters = new ArrayList<>(List.of(newBelow, oldBelow.length() + 1, depth - current.depth(), oldBelow + "%"));
        StringBuilder sql = new StringBuilder("UPDATE ").append(table(definition)).append(" SET ")
                .append(BTreeSettings.PATH_COLUMN).append(" = ? || SUBSTR(").append(BTreeSettings.PATH_COLUMN).append(", ?), ")
                .append(BTreeSettings.DEPTH_COLUMN).append(" = ").append(BTreeSettings.DEPTH_COLUMN).append(" + ? WHERE ")
                .append(BTreeSettings.PATH_COLUMN).append(" LIKE ?");
        appendTenant(definition, tenant, sql, parameters);
        jdbc.update(sql.toString(), parameters.toArray());
    }

    /** Refuses deleting a record that has records under it. */
    public void beforeDelete(BResourceDefinition definition, BaobabDocument document) {
        if (document.getId() == null) return;
        UUID own = BaobabUuidUtils.parseUuid(document.getId()).orElse(null);
        if (own == null) return;
        long children = countChildren(definition, own, tenant(definition));
        if (children > 0) {
            throw new BaobabValidationException(label(document) + " has " + count(children)
                    + " under it. Move or delete those first.");
        }
    }

    /** How many records sit directly under each of these, by parent id; parents with none are left out. */
    public Map<UUID, Long> childCounts(BResourceDefinition definition, List<UUID> parents, String readableIdsSql,
            List<Object> readableParameters) {
        Map<UUID, Long> counts = new java.util.LinkedHashMap<>();
        if (parents.isEmpty()) return counts;
        String parentColumn = definition.tree().parentField();
        List<Object> parameters = new ArrayList<>(parents);
        StringBuilder sql = new StringBuilder("SELECT ").append(parentColumn).append(", COUNT(*) FROM ").append(table(definition))
                .append(" WHERE ").append(parentColumn).append(" IN (")
                .append(String.join(", ", java.util.Collections.nCopies(parents.size(), "?"))).append(")");
        appendTenant(definition, tenant(definition), sql, parameters);
        if (readableIdsSql != null) {
            sql.append(" AND id IN (").append(readableIdsSql).append(")");
            parameters.addAll(readableParameters);
        }
        sql.append(" GROUP BY ").append(parentColumn);
        jdbc.query(sql.toString(), rs -> {
            counts.put(BaobabUuidUtils.toUuid(rs.getObject(1)), rs.getLong(2));
        }, parameters.toArray());
        return counts;
    }

    /**
     * Fills the path and level of records that have none: every record when a type becomes a tree, one level per
     * statement from the top down. Records in a loop left by data from before keep none and are reported.
     */
    public int fillMissing(BResourceDefinition definition) {
        String table = table(definition);
        String path = BTreeSettings.PATH_COLUMN;
        String depth = BTreeSettings.DEPTH_COLUMN;
        String parent = definition.tree().parentField();
        int filled = jdbc.update("UPDATE " + table + " SET " + path + " = '/', " + depth + " = 0 WHERE " + path
                + " IS NULL AND " + parent + " IS NULL");
        String idText = dialect == BaobabSqlDialect.POSTGRESQL ? "CAST(p.id AS varchar)" : "CAST(p.id AS VARCHAR(36))";
        for (int level = 0; level < BTreeSettings.MAX_DEPTH; level++) {
            int rows = jdbc.update("UPDATE " + table + " c SET " + path + " = (SELECT p." + path + " || " + idText
                    + " || '/' FROM " + table + " p WHERE p.id = c." + parent + "), " + depth + " = (SELECT p." + depth
                    + " + 1 FROM " + table + " p WHERE p.id = c." + parent + ") WHERE c." + path + " IS NULL AND EXISTS (SELECT 1 FROM "
                    + table + " p WHERE p.id = c." + parent + " AND p." + path + " IS NOT NULL)");
            filled += rows;
            if (rows == 0) break;
        }
        Long left = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + path + " IS NULL", Long.class);
        if (left != null && left > 0) {
            log.warn("{}: {} records could not be placed in the tree (they sit under each other, or are more than {} levels"
                    + " deep). Change their parent to place them.", definition.resourceName(), left, BTreeSettings.MAX_DEPTH);
        }
        return filled;
    }

    /** Run once the server has started: every tree type gets the paths it is missing, such as records saved before it became a tree. */
    public void fillAtStart() {
        for (BResourceDefinition definition : registry.listAll()) {
            if (!definition.isTree() || definition.virtualDocument() || definition.persistenceAdapter() != null) continue;
            try {
                Integer missing = jdbc.query("SELECT 1 FROM " + table(definition) + " WHERE " + BTreeSettings.PATH_COLUMN
                        + " IS NULL LIMIT 1", rs -> rs.next() ? 1 : 0);
                if (missing != null && missing > 0) {
                    log.info("{}: placed {} records in the tree.", definition.resourceName(), fillMissing(definition));
                }
            } catch (RuntimeException failed) {
                log.warn("{}: tree paths could not be checked at start: {}", definition.resourceName(), failed.getMessage());
            }
        }
    }

    private int deepestBelow(BResourceDefinition definition, Node node, String tenant) {
        List<Object> parameters = new ArrayList<>(List.of(node.below() + "%"));
        StringBuilder sql = new StringBuilder("SELECT MAX(").append(BTreeSettings.DEPTH_COLUMN).append(") FROM ")
                .append(table(definition)).append(" WHERE ").append(BTreeSettings.PATH_COLUMN).append(" LIKE ?");
        appendTenant(definition, tenant, sql, parameters);
        Integer deepest = jdbc.queryForObject(sql.toString(), Integer.class, parameters.toArray());
        return deepest == null ? node.depth() : deepest;
    }

    private long countChildren(BResourceDefinition definition, UUID parent, String tenant) {
        List<Object> parameters = new ArrayList<>(List.of(parent));
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM (SELECT 1 FROM ").append(table(definition))
                .append(" WHERE ").append(definition.tree().parentField()).append(" = ?");
        appendTenant(definition, tenant, sql, parameters);
        sql.append(" LIMIT ").append(COUNT_CAP + 1).append(") children");
        Long children = jdbc.queryForObject(sql.toString(), Long.class, parameters.toArray());
        return children == null ? 0 : children;
    }

    private boolean groupValue(BResourceDefinition definition, Node parent) {
        return registry == null ? true : com.baobab.core.Baobab.asSystem(() -> com.baobab.core.Baobab.db()
                .getDocumentById(definition, parent.id())
                .map(document -> isGroup(document, definition.tree())).orElse(false));
    }

    private static boolean isGroup(BaobabDocument document, BTreeSettings tree) {
        Object value = document.fieldValue(tree.groupField());
        return value instanceof Boolean flag ? flag : value != null && ("1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString()));
    }

    /** Saves that change a tree take turns per type on PostgreSQL: moves alone, new records together. */
    private void lock(BResourceDefinition definition, boolean exclusive) {
        if (dialect != BaobabSqlDialect.POSTGRESQL) return;
        jdbc.query("SELECT " + (exclusive ? "pg_advisory_xact_lock" : "pg_advisory_xact_lock_shared") + "(hashtext(?))",
                rs -> null, "baobab-tree:" + definition.tableName());
    }

    private static Optional<UUID> parentId(BaobabDocument document, BTreeSettings tree) {
        Object value = document.fieldValue(tree.parentField());
        return value == null || value.toString().isBlank() ? Optional.empty() : BaobabUuidUtils.parseUuid(value);
    }

    private static String label(BaobabDocument document) {
        return document.getName() == null ? "This record" : document.getName();
    }

    private static String count(long children) {
        return children > COUNT_CAP ? "more than " + String.format("%,d", COUNT_CAP) + " records"
                : children == 1 ? "1 record" : String.format("%,d", children) + " records";
    }

    private String table(BResourceDefinition definition) {
        return dialect.tableName(definition.tableName());
    }

    private static String tenant(BResourceDefinition definition) {
        return definition.tenantScoped() ? TenantContext.current().map(execution -> execution.tenantId()).orElse(null) : null;
    }

    private static void appendTenant(BResourceDefinition definition, String tenant, StringBuilder sql, List<Object> parameters) {
        if (definition.tenantScoped() && tenant != null) {
            sql.append(" AND tenant_id = ?");
            parameters.add(tenant);
        }
    }
}
