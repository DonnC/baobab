package com.baobab.core.query;

import com.baobab.core.security.TenantContext;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery.Aggregate;
import com.baobab.core.query.BaobabQuery.Column;
import com.baobab.core.query.BaobabQuery.Order;
import com.baobab.core.query.BaobabQuery.Spec;
import com.baobab.core.query.QueryFormula.Kind;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordAccess;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Plans and runs {@link BaobabQuery}s: one SQL statement per query, built on the list planner, so filters, record
 * limits and shares mean exactly what they mean in lists. Use {@code Baobab.query(...)} rather than this directly.
 */
@Component
public class BaobabQueries {
    static final int MAX_COLUMNS = 50;
    static final int MAX_FILTERS = 50;
    static final int MAX_GROUPS = 6;
    static final int MAX_JOINS = 8;
    static final int MAX_LINK_DEPTH = 3;
    static final int PAGE_TIMEOUT_SECONDS = 30;
    static final int STREAM_TIMEOUT_SECONDS = 600;
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern PATH = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
    private static final Set<BFieldType> NUMBERS = Set.of(BFieldType.INT, BFieldType.FLOAT, BFieldType.CURRENCY);

    private final BResourceRegistry registry;
    private final BaobabRecordAccess access;
    private final BaobabFieldPolicies policies;
    private final BaobabListQueryPlanner planner;
    private final BaobabDB db;

    public BaobabQueries(BResourceRegistry registry, BaobabRecordAccess access, BaobabFieldPolicies policies,
            BaobabListQueryPlanner planner, BaobabDB db) {
        this.registry = registry;
        this.access = access;
        this.policies = policies;
        this.planner = planner;
        this.db = db;
    }

    public BaobabQuery query(String documentType) {
        return new BaobabQuery(this, documentType);
    }

    public BaobabQuery query(Spec spec) {
        return new BaobabQuery(this, spec);
    }

    /** A planned query: its SQL and the result's column names, in order. */
    record Plan(ListQueryPlan query, List<String> columns) {
    }

    List<Map<String, Object>> rows(Spec spec) {
        Plan plan = plan(spec);
        List<Map<String, Object>> rows = new ArrayList<>();
        db.readOnlyQuery(plan.query().sql(), plan.query().parameters(), PAGE_TIMEOUT_SECONDS, 0,
                rs -> rows.add(row(rs, plan.columns())));
        return rows;
    }

    long count(Spec spec) {
        // Totals without groups make one row, however many records they add up.
        if (spec.groupBy().isEmpty() && spec.columns().stream().anyMatch(column -> column.aggregate() != null)) return 1;
        Planned planned = new Planner(spec).build();
        String sql = "SELECT COUNT(*) FROM (" + planned.selectFrom(true, false) + ") counted";
        long[] count = {0};
        db.readOnlyQuery(sql, planned.parameters(false), PAGE_TIMEOUT_SECONDS, 0, rs -> count[0] = rs.getLong(1));
        return count[0];
    }

    Map<String, Object> totals(Spec spec) {
        List<Column> totalled = spec.columns().stream().filter(column -> column.aggregate() != null).toList();
        if (totalled.isEmpty()) throw new BaobabValidationException("Totals need at least one totalled column, such as a sum or a count.");
        Spec ungrouped = new Spec(spec.documentType(), totalled, spec.where(), List.of(), List.of(), 1, 0);
        Plan plan = plan(ungrouped);
        Map<String, Object> totals = new LinkedHashMap<>();
        db.readOnlyQuery(plan.query().sql(), plan.query().parameters(), PAGE_TIMEOUT_SECONDS, 0,
                rs -> totals.putAll(row(rs, plan.columns())));
        return totals;
    }

    /** Plans the query and has the database check it without running it, as reports do when they are saved. */
    void check(Spec spec) {
        Plan plan = plan(spec);
        db.explain(plan.query().sql(), plan.query().parameters(), PAGE_TIMEOUT_SECONDS);
    }

    long stream(Spec spec, Consumer<Map<String, Object>> consumer) {
        Planned planned = new Planner(spec).build();
        // Every row, read 500 at a time from the database and handed on one by one: memory holds one fetch, however
        // many rows match. The time limit, not a row count, bounds how long an export may read.
        String sql = planned.selectFrom(false, true);
        long[] count = {0};
        db.readOnlyQuery(sql, planned.parameters(true), STREAM_TIMEOUT_SECONDS, 500, rs -> {
            count[0]++;
            consumer.accept(row(rs, planned.names));
        });
        return count[0];
    }


    Plan plan(Spec spec) {
        Planned planned = new Planner(spec).build();
        int limit = spec.limit() <= 0 ? BaobabQuery.DEFAULT_PAGE : Math.min(spec.limit(), BaobabQuery.MAX_PAGE);
        String sql = planned.selectFrom(false, true) + " LIMIT " + limit + " OFFSET " + Math.max(0, spec.offset());
        return new Plan(new ListQueryPlan(sql, planned.parameters(true)), planned.names);
    }

    private static Map<String, Object> row(ResultSet rs, List<String> names) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) row.put(names.get(i), value(rs.getObject(i + 1)));
        return row;
    }

    private static Object value(Object value) {
        if (value instanceof Date date) return date.toLocalDate();
        if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime();
        if (value instanceof OffsetDateTime time) return time.toLocalDateTime();
        if (value instanceof UUID id) return id.toString();
        if (value instanceof BigDecimal number) {
            BigDecimal plain = number.stripTrailingZeros();
            return plain.scale() < 0 ? plain.setScale(0) : plain;
        }
        if (value instanceof Number || value instanceof String || value instanceof Boolean || value == null) return value;
        return value.toString();
    }

    /** The parts of one query's SQL, to be put together as a page, a count or a stream. */
    private final class Planned {
        final List<String> names = new ArrayList<>();
        final List<String> selects = new ArrayList<>();
        final List<Object> selectParameters = new ArrayList<>();
        String from;
        final List<Object> fromParameters = new ArrayList<>();
        String groupBy = "";
        String orderBy = "";

        String selectFrom(boolean forCount, boolean ordered) {
            String select = forCount && groupBy.isEmpty() ? "1" : String.join(", ", selects);
            return "SELECT " + select + " FROM " + from + groupBy + (ordered ? orderBy : "");
        }

        List<Object> parameters(boolean withSelect) {
            List<Object> all = new ArrayList<>();
            if (withSelect || !groupBy.isEmpty()) all.addAll(selectParameters);
            all.addAll(fromParameters);
            return all;
        }
    }

    private record Join(String alias, BResourceDefinition definition, String sql, List<Object> parameters) {
    }

    /** Plans one query: checks every name against the caller's access, then writes the SQL. */
    private final class Planner {
        private final Spec spec;
        private final BResourceDefinition root;
        private final String tenantId;
        private final Map<String, Join> joins = new LinkedHashMap<>();
        private final Map<String, Set<String>> hidden = new HashMap<>();
        /**
         * Each document type's read conditions, worked out once per plan: two links to the same type (a transfer's
         * From and To branch) ask an app's record scope once. Only within this plan, where the person and workspace
         * can't change; every join still gets its own condition.
         */
        private final Map<String, List<FilterCriterion>> limits = new HashMap<>();

        private List<FilterCriterion> limits(String type) {
            return limits.computeIfAbsent(type, read -> access.conditions(read, BaobabRecordAccess.READ));
        }

        Planner(Spec spec) {
            if (spec.documentType() == null || spec.documentType().isBlank()) throw new BaobabValidationException("A query needs a document type.");
            this.spec = spec;
            this.root = reachable(spec.documentType());
            this.tenantId = root.tenantScoped() ? TenantContext.requireTenantId() : null;
        }

        Planned build() {
            List<Column> columns = spec.columns().isEmpty() ? defaultColumns() : spec.columns();
            if (columns.size() > MAX_COLUMNS) throw new BaobabValidationException("A query has at most " + MAX_COLUMNS + " columns.");
            if (spec.where().size() > MAX_FILTERS) throw new BaobabValidationException("A query has at most " + MAX_FILTERS + " filters.");
            if (spec.groupBy().size() > MAX_GROUPS) throw new BaobabValidationException("A query groups by at most " + MAX_GROUPS + " columns.");
            boolean totalled = columns.stream().anyMatch(column -> column.aggregate() != null);
            Planned planned = new Planned();
            Map<String, Integer> positions = new HashMap<>();
            // A group may name a column or the field it shows: "person" or "user_id" for user_id AS person.
            Map<String, Integer> fields = new HashMap<>();
            for (Column column : columns) {
                String as = column.as() == null || column.as().isBlank() ? column.expression() : column.as().trim();
                if (as == null || as.length() > 64) throw new BaobabValidationException("A column's name is empty or longer than 64 characters.");
                if (positions.containsKey(as)) throw new BaobabValidationException("Two columns are named \"" + as + "\".");
                boolean grouped = spec.groupBy().contains(as) || column.expression() != null && spec.groupBy().contains(column.expression().trim());
                if ((totalled || !spec.groupBy().isEmpty()) && column.aggregate() == null && !grouped) {
                    throw new BaobabValidationException("\"" + as + "\" must be grouped or totalled, since the query has totals or groups.");
                }
                QueryFormula.Sql sql = column(column);
                positions.put(as, planned.selects.size() + 1);
                if (column.aggregate() == null && column.expression() != null) fields.putIfAbsent(column.expression().trim(), planned.selects.size() + 1);
                planned.names.add(as);
                planned.selects.add(sql.sql() + " AS c" + (planned.selects.size() + 1));
                planned.selectParameters.addAll(sql.parameters());
            }
            List<String> groups = new ArrayList<>();
            for (String group : spec.groupBy()) {
                Integer position = positions.containsKey(group) ? positions.get(group) : fields.get(group);
                if (position == null) throw new BaobabValidationException("Grouped by \"" + group + "\", which is not a column.");
                groups.add(position.toString());
            }
            planned.groupBy = groups.isEmpty() ? "" : " GROUP BY " + String.join(", ", groups);
            List<String> order = new ArrayList<>();
            for (Order sort : spec.orderBy()) {
                Integer position = positions.get(sort.column());
                if (position == null) throw new BaobabValidationException("Sorted by \"" + sort.column() + "\", which is not a column.");
                order.add(position + (sort.descending() ? " DESC" : " ASC"));
            }
            if (!groups.isEmpty()) {
                groups.stream().filter(group -> order.stream().noneMatch(o -> o.startsWith(group + " "))).forEach(group -> order.add(group + " ASC"));
            } else if (!totalled) {
                // The list's own order, which its tenant/modified index serves: newest change first.
                if (order.isEmpty()) {
                    order.add("t.modified_at DESC");
                    order.add("t.created_at DESC");
                }
                order.add("t.id ASC");
            }
            planned.orderBy = order.isEmpty() ? "" : " ORDER BY " + String.join(", ", order);
            planned.from = from(planned.fromParameters);
            return planned;
        }

        private List<Column> defaultColumns() {
            return List.of(new Column("name", "name", null));
        }

        private QueryFormula.Sql column(Column column) {
            String expression = column.expression();
            if (column.aggregate() == Aggregate.COUNT && (expression == null || expression.isBlank() || expression.equals("*"))) {
                return new QueryFormula.Sql("COUNT(*)", Kind.NUMBER, List.of());
            }
            QueryFormula.Sql value = QueryFormula.compile(expression, this::field);
            if (column.aggregate() == null) return value;
            return switch (column.aggregate()) {
                case COUNT -> new QueryFormula.Sql("COUNT(" + value.sql() + ")", Kind.NUMBER, value.parameters());
                case COUNT_DISTINCT -> new QueryFormula.Sql("COUNT(DISTINCT " + value.sql() + ")", Kind.NUMBER, value.parameters());
                case SUM, AVG -> {
                    if (value.kind() != Kind.NUMBER) {
                        throw new BaobabValidationException(column.aggregate().name().toLowerCase() + " needs numbers, and \"" + expression + "\" is not one.");
                    }
                    yield new QueryFormula.Sql(column.aggregate().name() + "(" + value.sql() + ")", Kind.NUMBER, value.parameters());
                }
                case MIN, MAX -> new QueryFormula.Sql(column.aggregate().name() + "(" + value.sql() + ")", value.kind(), value.parameters());
            };
        }

        /** The SQL for a field or link path of the queried type, joining the linked types it passes through. */
        private QueryFormula.Sql field(String path) {
            if (!PATH.matcher(path).matches()) throw new BaobabValidationException("\"" + path + "\" is not a field name.");
            String[] parts = path.split("\\.");
            if (parts.length - 1 > MAX_LINK_DEPTH) {
                throw new BaobabValidationException("\"" + path + "\" follows more than " + MAX_LINK_DEPTH + " links.");
            }
            BResourceDefinition definition = root;
            String alias = "t";
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < parts.length - 1; i++) {
                BFieldDefinition link = readable(definition, parts[i], path);
                if (link.fieldtype() == BFieldType.TABLE) {
                    throw new BaobabValidationException("\"" + path + "\" reads child table rows, which a query can't select: each "
                            + "record would repeat once per row and its totals would count it again. Query the child rows' own type.");
                }
                if (link.fieldtype() != BFieldType.LINK || link.options() == null) {
                    throw new BaobabValidationException("\"" + parts[i] + "\" in \"" + path + "\" is not a Link field.");
                }
                prefix.append(prefix.isEmpty() ? "" : ".").append(parts[i]);
                Join join = join(prefix.toString(), alias, definition, link);
                alias = join.alias();
                definition = join.definition();
            }
            BFieldDefinition field = readable(definition, parts[parts.length - 1], path);
            if (field.fieldtype() == BFieldType.TABLE) {
                throw new BaobabValidationException("\"" + path + "\" is a child table; query its rows' own type instead.");
            }
            return typed(alias, field);
        }

        private QueryFormula.Sql typed(String alias, BFieldDefinition field) {
            BaobabSqlDialect dialect = planner.sqlDialect();
            boolean json = field.storage() == FieldStorage.JSONB;
            String base = json ? dialect.jsonTextExpression(alias, field.fieldname()) : alias + "." + field.fieldname();
            BFieldType type = field.fieldtype();
            if (NUMBERS.contains(type)) {
                return new QueryFormula.Sql(json ? "CAST(NULLIF(" + base + ", '') AS DECIMAL(30, 10))" : base, Kind.NUMBER, List.of());
            }
            if (type == BFieldType.DATE || type == BFieldType.DATETIME) {
                String target = type == BFieldType.DATE ? "DATE" : "TIMESTAMP";
                return new QueryFormula.Sql(json ? "CAST(NULLIF(" + base + ", '') AS " + target + ")" : base, Kind.DATE, List.of());
            }
            if (type == BFieldType.LINK && !json) return new QueryFormula.Sql("CAST(" + base + " AS VARCHAR(64))", Kind.TEXT, List.of());
            return new QueryFormula.Sql(base, Kind.TEXT, List.of());
        }

        private Join join(String path, String fromAlias, BResourceDefinition from, BFieldDefinition link) {
            Join existing = joins.get(path);
            if (existing != null) return existing;
            if (joins.size() >= MAX_JOINS) throw new BaobabValidationException("A query follows at most " + MAX_JOINS + " different links.");
            BResourceDefinition target = reachable(link.options());
            String alias = "j" + (joins.size() + 1);
            BaobabSqlDialect dialect = planner.sqlDialect();
            String key = link.storage() == FieldStorage.JSONB
                    ? dialect.jsonTextExpression(fromAlias, link.fieldname())
                    : fromAlias + "." + link.fieldname();
            String on = link.storage() == FieldStorage.JSONB ? "CAST(" + alias + ".id AS VARCHAR(64)) = " + key : alias + ".id = " + key;
            StringBuilder sql = new StringBuilder(" LEFT JOIN " + dialect.tableName(target.tableName()) + " " + alias + " ON " + on);
            List<Object> parameters = new ArrayList<>();
            if (target.tenantScoped()) {
                sql.append(" AND ").append(alias).append(".tenant_id = ?");
                parameters.add(TenantContext.requireTenantId());
            }
            List<FilterCriterion> targetLimits = limits(target.resourceName());
            if (!targetLimits.isEmpty()) {
                ListQueryPlan ids = planner.planIdQuery(target, targetLimits, target.tenantScoped() ? TenantContext.requireTenantId() : null);
                sql.append(" AND ").append(alias).append(".id IN (").append(ids.sql()).append(")");
                parameters.addAll(ids.parameters());
            }
            Join join = new Join(alias, target, sql.toString(), parameters);
            joins.put(path, join);
            return join;
        }

        /** The records within reach that match the filters, as the derived table {@code t}, then the joins. */
        private String from(List<Object> parameters) {
            checkFilters(spec.where());
            List<FilterCriterion> filters = new ArrayList<>(limits(root.resourceName()));
            filters.addAll(spec.where());
            ListQueryPlan base = planner.planIdQuery(root, filters, tenantId);
            if (!base.sql().startsWith("SELECT id FROM ")) throw new IllegalStateException("Unexpected id query: " + base.sql());
            StringBuilder sql = new StringBuilder("(SELECT * FROM ").append(base.sql().substring("SELECT id FROM ".length())).append(") t");
            parameters.addAll(base.parameters());
            for (Join join : joins.values()) {
                sql.append(join.sql());
                parameters.addAll(join.parameters());
            }
            return sql.toString();
        }

        private void checkFilters(List<FilterCriterion> filters) {
            for (FilterCriterion filter : filters) {
                if (filter.operator() == SqlFilterOperator.IN_RECORDS) continue;
                if (filter.operator() == SqlFilterOperator.ANY_OF) {
                    filter.groups().forEach(this::checkFilters);
                    continue;
                }
                String[] parts = filter.field().split("\\.");
                if (parts.length > 2) {
                    throw new BaobabValidationException("Filter \"" + filter.field() + "\" follows more than one link; filter on a field of the linked record itself.");
                }
                BFieldDefinition first = readable(root, parts[0], filter.field());
                if (parts.length == 2) {
                    if (first.options() == null) throw new BaobabValidationException("\"" + parts[0] + "\" is not a Link or child table.");
                    readable(reachable(first.options()), parts[1], filter.field());
                }
            }
        }

        private BResourceDefinition reachable(String type) {
            BResourceDefinition definition = registry.getRequired(type);
            if (!access.canReach(definition.resourceName(), BaobabRecordAccess.READ)) {
                throw new BaobabPermissionDeniedException("You may not read " + definition.resourceName() + ".");
            }
            return definition;
        }

        /** A field the caller may read; never a secret, and never one hidden from them. */
        private BFieldDefinition readable(BResourceDefinition definition, String name, String path) {
            if (!NAME.matcher(name).matches()) throw new BaobabValidationException("\"" + path + "\" is not a field name.");
            BFieldDefinition field = BaobabListQueryPlanner.systemFieldOf(name).orElseGet(() -> definition.fields().stream()
                    .filter(candidate -> candidate.fieldname().equals(name)).findFirst()
                    .orElseThrow(() -> new BaobabValidationException(definition.resourceName() + " has no field \"" + name + "\" (in \"" + path + "\").")));
            if (field.fieldtype() == BFieldType.SECRET) throw new BaobabValidationException("\"" + path + "\" is a secret field and can't be queried.");
            if (hidden.computeIfAbsent(definition.resourceName(), type -> policies.unreadableFields(definition)).contains(name)) {
                throw new BaobabPermissionDeniedException("\"" + path + "\" is hidden from you.");
            }
            return field;
        }
    }
}
