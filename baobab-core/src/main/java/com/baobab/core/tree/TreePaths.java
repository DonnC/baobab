package com.baobab.core.tree;

import com.baobab.core.async.BaobabAsync;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabUuidUtils;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Keeps the path and level of every record of a tree type, and enforces the tree rules on every save and delete.
 * A record's path lists its ancestors' ids, root first, as {@code /id1/id2/}; a top record's path is {@code /}.
 * Everything under a record is then one indexed "starts with" match on the path, and a move rewrites only the
 * moved branch.
 *
 * <p>A save that changes neither the parent nor the group flag costs nothing here: no lock, no read of the branch, no
 * write. A new record, a move and unticking a group take a lock for the type and workspace on PostgreSQL before they
 * read or write anything (shared for new records, alone for the others), so rules checked under it still hold when
 * the save commits.</p>
 */
@Component
public class TreePaths implements BaobabListQueryPlanner.TreeLocator<TreePaths.Node> {
    private static final Logger log = LoggerFactory.getLogger(TreePaths.class);
    /** A move rewrites its branch in one statement; a bigger branch is refused. */
    public static final int MAX_MOVED = 10_000;
    /** Children counted before a delete is refused, or shown as "100+". */
    public static final int COUNT_CAP = 100;
    /** Records placed per statement when paths are filled. */
    private static final int FILL_BATCH = 10_000;

    private final JdbcTemplate jdbc;
    private final BResourceRegistry registry;
    private final BaobabSqlDialect dialect;
    /** Fills run one at a time ({@code tree.fill} has a limit of 1), off the request path. */
    private static final Duration FILL_LIMIT = Duration.ofHours(1);
    /** Spring's shared engine; a standalone one is made only when none was injected (plain unit tests). */
    private volatile BaobabAsync async;
    private final Set<String> filling = ConcurrentHashMap.newKeySet();
    private final Set<String> again = ConcurrentHashMap.newKeySet();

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

    /** What a save changes in the tree, worked out before it is written and carried to {@link #afterSave}. */
    public record Change(Kind kind, Node parent, Node current) {
        public enum Kind { NONE, INSERT, MOVE, UNGROUP }

        static final Change NONE = new Change(Kind.NONE, null, null);
    }

    /** Placed records only; a record not placed yet is filled in the background and is not found meanwhile. */
    @Override
    public Optional<Node> locate(BResourceDefinition definition, String tenantId, String nameOrId) {
        Optional<Node> node = find(definition, tenantId, nameOrId);
        if (node.isPresent() && node.get().path() == null) {
            fillSoon(definition);
        }
        return node.filter(found -> found.path() != null);
    }

    /** Several placed records by name, in one read. */
    public List<Node> locateAll(BResourceDefinition definition, String tenantId, Collection<String> names) {
        if (names.isEmpty()) return List.of();
        List<Object> parameters = new ArrayList<>(names);
        StringBuilder sql = new StringBuilder(select(definition)).append("name IN (")
                .append(String.join(", ", Collections.nCopies(names.size(), "?"))).append(")");
        appendTenant(definition, tenantId, sql, parameters);
        return jdbc.query(sql.toString(), (rs, row) -> node(rs), parameters.toArray()).stream()
                .filter(node -> node.path() != null).toList();
    }

    private Optional<Node> find(BResourceDefinition definition, String tenantId, String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) return Optional.empty();
        List<Object> parameters = new ArrayList<>();
        StringBuilder sql = new StringBuilder(select(definition));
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
        List<Node> rows = jdbc.query(sql.toString(), (rs, row) -> node(rs), parameters.toArray());
        return rows.stream().filter(node -> id.isPresent() && node.id().equals(id.get())).findFirst()
                .or(() -> rows.stream().findFirst());
    }

    private record KeptIds(long at, Optional<List<UUID>> ids) {}
    private final Map<String, KeptIds> recentIds = new ConcurrentHashMap<>();

    @Override
    public Optional<List<UUID>> idsUnder(BResourceDefinition definition, String tenantId,
            BaobabListQueryPlanner.TreeLocator.Place place, int max) {
        // A list and its count plan the same filter moments apart: answer both from one read.
        String key = definition.tableName() + "|" + tenantId + "|" + place.below() + "|" + max;
        long now = System.currentTimeMillis();
        KeptIds kept = recentIds.get(key);
        if (kept != null && now - kept.at() < 2_000) return kept.ids();
        if (recentIds.size() > 1_000) recentIds.clear();
        Optional<List<UUID>> ids = readIdsUnder(definition, tenantId, place, max);
        // Large subtrees are read again rather than kept, so a thousand kept answers stay small in memory.
        if (ids.map(found -> found.size() <= 2_000).orElse(true)) recentIds.put(key, new KeptIds(now, ids));
        return ids;
    }

    private Optional<List<UUID>> readIdsUnder(BResourceDefinition definition, String tenantId,
            BaobabListQueryPlanner.TreeLocator.Place place, int max) {
        StringBuilder sql = new StringBuilder("SELECT id FROM ").append(table(definition)).append(" WHERE ")
                .append(BTreeSettings.PATH_COLUMN).append(" LIKE '").append(BaobabListQueryPlanner.pathLiteral(place.below())).append("%'");
        List<Object> parameters = new ArrayList<>();
        if (tenantId != null && definition.tenantScoped()) {
            sql.append(" AND tenant_id = ?");
            parameters.add(tenantId);
        }
        sql.append(" LIMIT ").append(max + 1);
        List<UUID> ids = jdbc.query(sql.toString(), (rs, row) -> BaobabUuidUtils.toUuid(rs.getObject(1)), parameters.toArray());
        return ids.size() > max ? Optional.empty() : Optional.of(ids);
    }

    @Override
    public boolean fewRows(String select, List<Object> parameters, int max) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM (" + select + " LIMIT " + (max + 1) + ") few", Long.class, parameters.toArray());
        return count != null && count <= max;
    }

    private String select(BResourceDefinition definition) {
        return "SELECT id, name, " + BTreeSettings.PATH_COLUMN + ", " + BTreeSettings.DEPTH_COLUMN + " FROM "
                + table(definition) + " WHERE ";
    }

    private static Node node(ResultSet rs) throws SQLException {
        return new Node(BaobabUuidUtils.toUuid(rs.getObject(1)), rs.getString(2), rs.getString(3), rs.getInt(4));
    }

    /** The stored parent, group flag and place of one record. */
    private record Stored(Node node, UUID parent, boolean group) {
    }

    private Optional<Stored> stored(BResourceDefinition definition, UUID id, String tenant) {
        BTreeSettings tree = definition.tree();
        String group = tree.groupField() == null ? "NULL" : column(definition, tree.groupField());
        List<Object> parameters = new ArrayList<>(List.of(id));
        StringBuilder sql = new StringBuilder("SELECT id, name, ").append(BTreeSettings.PATH_COLUMN).append(", ")
                .append(BTreeSettings.DEPTH_COLUMN).append(", ").append(tree.parentField()).append(", ").append(group)
                .append(" FROM ").append(table(definition)).append(" WHERE id = ?");
        appendTenant(definition, tenant, sql, parameters);
        return jdbc.query(sql.toString(), (rs, row) -> new Stored(node(rs),
                rs.getObject(5) == null ? null : BaobabUuidUtils.toUuid(rs.getObject(5)), flag(rs.getObject(6))), parameters.toArray())
                .stream().findFirst();
    }

    /**
     * Refuses a save that would break the tree: a loop, a parent that is not a group, too many levels, a group with
     * records under it unticked. Returns what the save changes, for {@link #afterSave}.
     */
    public Change beforeSave(BResourceDefinition definition, BaobabDocument document) {
        BTreeSettings tree = definition.tree();
        String tenant = tenant(definition);
        UUID own = document.getId() == null ? null : BaobabUuidUtils.parseUuid(document.getId()).orElse(null);
        Optional<UUID> parentId = parentId(document, tree);
        Stored stored = own == null ? null : stored(definition, own, tenant).orElse(null);
        boolean inserting = stored == null || stored.node().path() == null;
        boolean moving = !inserting && !Objects.equals(parentId.orElse(null), stored.parent());
        boolean ungrouping = !inserting && tree.groupField() != null && stored.group() && !isGroup(document, tree);
        if (!inserting && !moving && !ungrouping) {
            return Change.NONE;
        }
        // Taken before anything else is read, so what is checked below still holds when the save commits.
        lock(definition, tenant, moving || ungrouping);
        Node current = stored == null ? null : stored(definition, own, tenant).map(Stored::node).orElse(null);
        Change.Kind kind = moving ? Change.Kind.MOVE : inserting ? Change.Kind.INSERT : Change.Kind.UNGROUP;
        if (ungrouping) {
            long children = countChildren(definition, own, tenant);
            if (children > 0) {
                throw new BaobabValidationException(label(document) + " has " + count(children)
                        + " under it, so it must stay a group. Move or delete those first.");
            }
        }
        if (parentId.isEmpty()) {
            return new Change(kind, null, current);
        }
        if (parentId.get().equals(own)) {
            throw new BaobabValidationException(label(document) + " cannot sit under itself.");
        }
        Node parent = requireParent(definition, tenant, parentId.get());
        if (own != null && parent.path().contains("/" + own + "/")) {
            throw new BaobabValidationException(label(document) + " cannot move under " + parent.name()
                    + ", because " + parent.name() + " is under it.");
        }
        if (kind != Change.Kind.UNGROUP && tree.groupField() != null && !storedGroup(definition, parent.id(), tenant)) {
            throw new BaobabValidationException(parent.name() + " is not a group, so nothing can sit under it.");
        }
        int depth = parent.depth() + 1;
        int deepestBelow = moving && current != null && current.path() != null
                ? deepestBelow(definition, current, tenant) - current.depth() : 0;
        if (depth + deepestBelow > tree.depthLimit()) {
            throw new BaobabValidationException(definition.resourceLabel() + " allows " + tree.depthLimit()
                    + " levels below a top record; this would make " + (depth + deepestBelow) + ".");
        }
        return new Change(kind, parent, current);
    }

    /** Writes the saved record's path and level, and moves its branch when its parent changed. */
    public void afterSave(BResourceDefinition definition, BaobabDocument saved, Change change) {
        if (change.kind() == Change.Kind.NONE || change.kind() == Change.Kind.UNGROUP) {
            return;
        }
        String tenant = tenant(definition);
        UUID own = BaobabUuidUtils.toUuid(saved.getId());
        String path = change.parent() == null ? "/" : change.parent().below();
        int depth = change.parent() == null ? 0 : change.parent().depth() + 1;
        try {
            if (change.kind() == Change.Kind.MOVE && change.current() != null && change.current().path() != null) {
                moveBranch(definition, tenant, change.current(), path, depth);
            }
            List<Object> parameters = new ArrayList<>(List.of(path, depth, own));
            StringBuilder sql = new StringBuilder("UPDATE ").append(table(definition)).append(" SET ")
                    .append(BTreeSettings.PATH_COLUMN).append(" = ?, ").append(BTreeSettings.DEPTH_COLUMN).append(" = ? WHERE id = ?");
            appendTenant(definition, tenant, sql, parameters);
            jdbc.update(sql.toString(), parameters.toArray());
        } catch (PessimisticLockingFailureException busy) {
            throw new BaobabConflictException("Someone else is changing this part of " + definition.resourceLabel()
                    + " right now. Try again.");
        }
    }

    private void moveBranch(BResourceDefinition definition, String tenant, Node current, String path, int depth) {
        String oldBelow = BaobabListQueryPlanner.pathLiteral(current.below());
        String newBelow = path + current.id() + "/";
        List<Object> countParameters = new ArrayList<>();
        StringBuilder count = new StringBuilder("SELECT COUNT(*) FROM (SELECT 1 FROM ").append(table(definition))
                .append(" WHERE ").append(BTreeSettings.PATH_COLUMN).append(" LIKE '").append(oldBelow).append("%'");
        appendTenant(definition, tenant, count, countParameters);
        count.append(" LIMIT ").append(MAX_MOVED + 1).append(") moved");
        Long moved = jdbc.queryForObject(count.toString(), Long.class, countParameters.toArray());
        if (moved != null && moved > MAX_MOVED) {
            throw new BaobabValidationException(current.name() + " has more than " + String.format("%,d", MAX_MOVED)
                    + " records under it, too many to move at once. Move its branches one at a time.");
        }
        List<Object> parameters = new ArrayList<>(List.of(newBelow, oldBelow.length() + 1, depth - current.depth()));
        StringBuilder sql = new StringBuilder("UPDATE ").append(table(definition)).append(" SET ")
                .append(BTreeSettings.PATH_COLUMN).append(" = ? || SUBSTR(").append(BTreeSettings.PATH_COLUMN).append(", ?), ")
                .append(BTreeSettings.DEPTH_COLUMN).append(" = ").append(BTreeSettings.DEPTH_COLUMN).append(" + ? WHERE ")
                .append(BTreeSettings.PATH_COLUMN).append(" LIKE '").append(oldBelow).append("%'");
        appendTenant(definition, tenant, sql, parameters);
        jdbc.update(sql.toString(), parameters.toArray());
    }

    /** Refuses deleting a record that has records under it. */
    public void beforeDelete(BResourceDefinition definition, BaobabDocument document) {
        if (document.getId() == null) return;
        UUID own = BaobabUuidUtils.parseUuid(document.getId()).orElse(null);
        if (own == null) return;
        String tenant = tenant(definition);
        lock(definition, tenant, false);
        long children = countChildren(definition, own, tenant);
        if (children > 0) {
            throw new BaobabValidationException(label(document) + " has " + count(children)
                    + " under it. Move or delete those first.");
        }
    }

    /**
     * How many records sit directly under each of these, by parent id, counting at most {@value #COUNT_CAP} + 1 each
     * so a wide branch is never read whole; parents with none are left out.
     */
    public Map<UUID, Long> childCounts(BResourceDefinition definition, List<UUID> parents, String readableIdsSql,
            List<Object> readableParameters) {
        Map<UUID, Long> counts = new LinkedHashMap<>();
        if (parents.isEmpty()) return counts;
        String parentColumn = definition.tree().parentField();
        String tenant = tenant(definition);
        List<Object> parameters = new ArrayList<>();
        StringBuilder inner = new StringBuilder("SELECT 1 FROM ").append(table(definition)).append(" c WHERE c.")
                .append(parentColumn).append(" = p.id");
        if (definition.tenantScoped() && tenant != null) {
            inner.append(" AND c.tenant_id = ?");
            parameters.add(tenant);
        }
        if (readableIdsSql != null) {
            inner.append(" AND c.id IN (").append(readableIdsSql).append(")");
            parameters.addAll(readableParameters);
        }
        inner.append(" LIMIT ").append(COUNT_CAP + 1);
        String marks = String.join(", ", Collections.nCopies(parents.size(), "?"));
        StringBuilder sql;
        if (dialect == BaobabSqlDialect.POSTGRESQL) {
            // Each parent counts at most COUNT_CAP + 1 children through the child index, however wide its branch.
            sql = new StringBuilder("SELECT p.id, n.children FROM ").append(table(definition)).append(" p CROSS JOIN LATERAL (SELECT COUNT(*) AS children FROM (")
                    .append(inner).append(") x) n WHERE p.id IN (").append(marks).append(")");
        } else {
            // H2 cannot see the outer row inside a derived table: one grouped count, for local development.
            parameters.clear();
            sql = new StringBuilder("SELECT c.").append(parentColumn).append(", COUNT(*) FROM ").append(table(definition))
                    .append(" c WHERE c.").append(parentColumn).append(" IN (").append(marks).append(")");
            parameters.addAll(parents);
            if (definition.tenantScoped() && tenant != null) {
                sql.append(" AND c.tenant_id = ?");
                parameters.add(tenant);
            }
            if (readableIdsSql != null) {
                sql.append(" AND c.id IN (").append(readableIdsSql).append(")");
                parameters.addAll(readableParameters);
            }
            sql.append(" GROUP BY c.").append(parentColumn);
        }
        if (dialect == BaobabSqlDialect.POSTGRESQL) parameters.addAll(parents);
        jdbc.query(sql.toString(), rs -> {
            long count = Math.min(rs.getLong(2), COUNT_CAP + 1);
            if (count > 0) counts.put(BaobabUuidUtils.toUuid(rs.getObject(1)), count);
        }, parameters.toArray());
        return counts;
    }

    /**
     * Ids of readable records whose parent is not readable, in one query, ordered like a tree level: a scoped
     * person sees them as top records.
     */
    public List<UUID> underHidden(BResourceDefinition definition, String readableIdsSql, List<Object> readableParameters,
            String orderColumn, int limit) {
        String parent = definition.tree().parentField();
        List<Object> parameters = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT c.id FROM ").append(table(definition)).append(" c WHERE c.")
                .append(parent).append(" IS NOT NULL");
        String tenant = tenant(definition);
        if (definition.tenantScoped() && tenant != null) {
            sql.append(" AND c.tenant_id = ?");
            parameters.add(tenant);
        }
        sql.append(" AND c.id IN (").append(readableIdsSql).append(")");
        parameters.addAll(readableParameters);
        sql.append(" AND c.").append(parent).append(" NOT IN (").append(readableIdsSql).append(")");
        parameters.addAll(readableParameters);
        sql.append(" ORDER BY c.").append(orderColumn).append(", c.id LIMIT ").append(Math.max(1, limit));
        return jdbc.query(sql.toString(), (rs, row) -> BaobabUuidUtils.toUuid(rs.getObject(1)), parameters.toArray());
    }

    /** Sets every record's path again, for when parents were changed outside Baobab. Fills in the background. */
    public void rebuild(BResourceDefinition definition) {
        jdbc.update("UPDATE " + table(definition) + " SET " + BTreeSettings.PATH_COLUMN + " = NULL, "
                + BTreeSettings.DEPTH_COLUMN + " = NULL");
        fillSoon(definition);
    }

    /** Fills missing paths in the background, once per type at a time. */
    public void fillSoon(BResourceDefinition definition) {
        // Started once the current transaction commits, so the fill sees what it changed.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            startFill(definition);
                        }
                    });
            return;
        }
        startFill(definition);
    }

    private void startFill(BResourceDefinition definition) {
        String type = definition.resourceName();
        if (!filling.add(type)) {
            // A fill is running and may have read the table before this request: it runs once more when it ends.
            again.add(type);
            return;
        }
        BaobabAsync.Work fill = () -> {
            try {
                do {
                    again.remove(type);
                    fillMissing(definition);
                } while (again.contains(type));
            } catch (RuntimeException failed) {
                log.warn("{}: tree paths could not be filled: {}", type, failed.getMessage());
            } finally {
                filling.remove(type);
                if (again.remove(type)) startFill(definition);
            }
        };
        try {
            async().run().name("tree.fill").within(FILL_LIMIT).background(fill);
        } catch (BaobabAsyncException busy) {
            filling.remove(type);
            log.warn("{}: tree paths are filled later: {}", type, busy.getMessage());
        }
    }

    @Autowired(required = false)
    void setAsync(BaobabAsync async) {
        this.async = async;
    }

    private BaobabAsync async() {
        BaobabAsync engine = async;
        if (engine != null) return engine;
        synchronized (this) {
            if (async == null) async = new BaobabAsync();
            return async;
        }
    }

    /**
     * Fills the path and level of records that have none, from the top down, {@value #FILL_BATCH} records per
     * statement. On PostgreSQL only one server fills a type at a time. Records in a loop left by data from before
     * keep none and are reported.
     */
    public int fillMissing(BResourceDefinition definition) {
        if (dialect != BaobabSqlDialect.POSTGRESQL) {
            return fill(definition);
        }
        String key = "baobab-tree-fill:" + definition.tableName();
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            // One connection holds the session lock and runs the fill, so it is released where it was taken.
            JdbcTemplate same = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            if (!Boolean.TRUE.equals(same.queryForObject("SELECT pg_try_advisory_lock(hashtext(?))", Boolean.class, key))) {
                return false;
            }
            try {
                fill(definition, same);
            } finally {
                same.queryForObject("SELECT pg_advisory_unlock(hashtext(?))", Boolean.class, key);
            }
            return true;
        })) ? 1 : 0;
    }

    private int fill(BResourceDefinition definition) {
        return fill(definition, jdbc);
    }

    private int fill(BResourceDefinition definition, JdbcTemplate jdbc) {
        String table = table(definition);
        String path = BTreeSettings.PATH_COLUMN;
        String depth = BTreeSettings.DEPTH_COLUMN;
        String parent = definition.tree().parentField();
        int filled = 0;
        int rows;
        do {
            rows = jdbc.update("UPDATE " + table + " SET " + path + " = '/', " + depth + " = 0 WHERE id IN (SELECT id FROM "
                    + table + " WHERE " + path + " IS NULL AND " + parent + " IS NULL LIMIT " + FILL_BATCH + ")");
            filled += rows;
        } while (rows == FILL_BATCH);
        String idText = dialect == BaobabSqlDialect.POSTGRESQL ? "CAST(p.id AS varchar)" : "CAST(p.id AS VARCHAR(36))";
        for (int level = 0; level < BTreeSettings.MAX_DEPTH; level++) {
            int levelRows = 0;
            do {
                rows = jdbc.update("UPDATE " + table + " c SET " + path + " = (SELECT p." + path + " || " + idText
                        + " || '/' FROM " + table + " p WHERE p.id = c." + parent + "), " + depth + " = (SELECT p." + depth
                        + " + 1 FROM " + table + " p WHERE p.id = c." + parent + ") WHERE c.id IN (SELECT k.id FROM " + table
                        + " k JOIN " + table + " p ON p.id = k." + parent + " WHERE k." + path + " IS NULL AND p." + path
                        + " IS NOT NULL LIMIT " + FILL_BATCH + ")");
                levelRows += rows;
            } while (rows == FILL_BATCH);
            filled += levelRows;
            if (levelRows == 0) break;
        }
        Long left = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + path + " IS NULL", Long.class);
        if (left != null && left > 0) {
            log.warn("{}: {} records could not be placed in the tree (they sit under each other, or are more than {} levels"
                    + " deep). Change their parent to place them.", definition.resourceName(), left, BTreeSettings.MAX_DEPTH);
        }
        return filled;
    }

    /** Run once the server has started: every tree type missing paths, such as records saved before it became a tree, is filled in the background. */
    public void fillAtStart() {
        for (BResourceDefinition definition : registry.listAll()) {
            if (!definition.isTree() || definition.virtualDocument() || definition.persistenceAdapter() != null) continue;
            try {
                Integer missing = jdbc.query("SELECT 1 FROM " + table(definition) + " WHERE " + BTreeSettings.PATH_COLUMN
                        + " IS NULL LIMIT 1", rs -> rs.next() ? 1 : 0);
                if (missing != null && missing > 0) fillSoon(definition);
            } catch (RuntimeException failed) {
                log.warn("{}: tree paths could not be checked at start: {}", definition.resourceName(), failed.getMessage());
            }
        }
    }

    private Node requireParent(BResourceDefinition definition, String tenant, UUID parentId) {
        Node parent = find(definition, tenant, parentId.toString()).orElseThrow(() ->
                new BaobabValidationException("The " + definition.resourceLabel() + " chosen as parent does not exist."));
        if (parent.path() == null) {
            fillSoon(definition);
            throw new BaobabValidationException(parent.name() + " is still being placed in the tree. Try again in a minute.");
        }
        return parent;
    }

    private int deepestBelow(BResourceDefinition definition, Node node, String tenant) {
        List<Object> parameters = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT MAX(").append(BTreeSettings.DEPTH_COLUMN).append(") FROM ")
                .append(table(definition)).append(" WHERE ").append(BTreeSettings.PATH_COLUMN).append(" LIKE '")
                .append(BaobabListQueryPlanner.pathLiteral(node.below())).append("%'");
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

    private boolean storedGroup(BResourceDefinition definition, UUID id, String tenant) {
        return stored(definition, id, tenant).map(Stored::group).orElse(false);
    }

    /** The column or JSON value holding a field, for reading. */
    private String column(BResourceDefinition definition, String fieldname) {
        BFieldDefinition field = definition.getRequiredField(fieldname);
        return field.storage() == FieldStorage.JSONB ? dialect.jsonTextExpression(null, fieldname) : fieldname;
    }

    private static boolean flag(Object value) {
        return BaobabFieldValues.isTruthy(value);
    }

    private static boolean isGroup(BaobabDocument document, BTreeSettings tree) {
        return flag(document.fieldValue(tree.groupField()));
    }

    /**
     * Saves that change a tree take turns per type and workspace on PostgreSQL: moves and ungrouping alone, new records
     * and deletes together. Transaction-scoped, so a pooler in transaction mode keeps working.
     */
    private void lock(BResourceDefinition definition, String tenant, boolean exclusive) {
        if (dialect != BaobabSqlDialect.POSTGRESQL) return;
        jdbc.query("SELECT " + (exclusive ? "pg_advisory_xact_lock" : "pg_advisory_xact_lock_shared") + "(hashtext(?), hashtext(?))",
                rs -> null, "baobab-tree:" + definition.tableName(), tenant == null ? "" : tenant);
    }

    private static Optional<UUID> parentId(BaobabDocument document, BTreeSettings tree) {
        Object value = document.fieldValue(tree.parentField());
        return value == null || value.toString().isBlank() ? Optional.empty() : BaobabUuidUtils.parseUuid(value);
    }

    private static String label(BaobabDocument document) {
        return document.getName() == null ? "This record" : document.getName();
    }

    private static String count(long children) {
        return children > COUNT_CAP ? "more than " + COUNT_CAP + " records"
                : children == 1 ? "1 record" : children + " records";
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
