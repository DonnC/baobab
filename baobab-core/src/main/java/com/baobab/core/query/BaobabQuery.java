package com.baobab.core.query;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.persistence.FilterCriterion;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * A read of one document type as the current user may see it: columns, link paths, formulas, filters, groups and
 * totals, run as one SQL statement in the database. Start one with {@code Baobab.query("Invoice")}.
 *
 * <pre>{@code
 * Baobab.query("SalesInvoice")
 *     .select("name", "customer.customer_name", "total")
 *     .where("status", "=", "Submitted")
 *     .orderBy("total", true)
 *     .limit(50)
 *     .rows();
 *
 * Baobab.query("SalesInvoice")
 *     .groupBy("customer.region", "currency")
 *     .sum("total", "invoice_total").count("invoices")
 *     .sum("total - discount", "net")
 *     .rows();
 * }</pre>
 *
 * <p>The same permissions, record limits, shares and hidden fields apply as in lists: a field the user may not read
 * can't be shown, filtered, grouped or totalled, and a link path only reaches linked records they may read (others
 * read as empty). Link paths follow Link fields up to three deep, such as {@code project.client.city}; child table
 * rows can't be selected, since joining them would repeat each record once per row and inflate its totals. A page has
 * at most {@value #MAX_PAGE} rows; {@link #stream} reads every row a piece at a time for exports.</p>
 */
public final class BaobabQuery {
    public static final int DEFAULT_PAGE = 50;
    public static final int MAX_PAGE = 1000;

    /** How a column is totalled; empty for a plain value. */
    public enum Aggregate {
        COUNT, COUNT_DISTINCT, SUM, AVG, MIN, MAX;

        /** {@code "sum"}, {@code "count_distinct"} and so on, in any case. */
        @com.fasterxml.jackson.annotation.JsonCreator
        public static Aggregate fromValue(String value) {
            try {
                return value == null || value.isBlank() ? null : valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new BaobabValidationException("Unknown total \"" + value + "\". Use count, count_distinct, sum, avg, min or max.");
            }
        }

        @com.fasterxml.jackson.annotation.JsonValue
        public String toValue() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * One column: its name in the result ({@code as}), what it reads ({@code expression}: a field, a link path or a
     * formula) and how it is totalled, if at all.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Column(@JsonProperty("as") String as,
            @JsonProperty("expression") @com.fasterxml.jackson.annotation.JsonAlias("expr") String expression,
            @JsonProperty("aggregate") @com.fasterxml.jackson.annotation.JsonAlias({"aggr", "agg"}) Aggregate aggregate) {
    }

    /** Sorting by a column, named by its {@code as}. */
    public record Order(@JsonProperty("column") @com.fasterxml.jackson.annotation.JsonAlias("col") String column,
            @JsonProperty("descending") @com.fasterxml.jackson.annotation.JsonAlias("desc") boolean descending) {
    }

    /** Everything a query asks for, as plain data: what a saved report, REST and the Java builder share. */
    public record Spec(@JsonProperty("document_type") String documentType, @JsonProperty("columns") List<Column> columns,
            @JsonProperty("where") List<FilterCriterion> where,
            @JsonProperty("group_by") @com.fasterxml.jackson.annotation.JsonAlias("group") List<String> groupBy,
            @JsonProperty("order_by") @com.fasterxml.jackson.annotation.JsonAlias("order") List<Order> orderBy, @JsonProperty("limit") int limit,
            @JsonProperty("offset") int offset) {
        public Spec {
            columns = columns == null ? List.of() : List.copyOf(columns);
            where = where == null ? List.of() : List.copyOf(where);
            groupBy = groupBy == null ? List.of() : List.copyOf(groupBy);
            orderBy = orderBy == null ? List.of() : List.copyOf(orderBy);
        }
    }

    private final BaobabQueries queries;
    private final String documentType;
    private final List<Column> columns = new ArrayList<>();
    private final List<FilterCriterion> where = new ArrayList<>();
    private final List<String> groupBy = new ArrayList<>();
    private final List<Order> orderBy = new ArrayList<>();
    private int limit = DEFAULT_PAGE;
    private int offset;

    BaobabQuery(BaobabQueries queries, String documentType) {
        this.queries = queries;
        this.documentType = documentType;
    }

    BaobabQuery(BaobabQueries queries, Spec spec) {
        this(queries, spec.documentType());
        columns.addAll(spec.columns());
        where.addAll(spec.where());
        groupBy.addAll(spec.groupBy());
        orderBy.addAll(spec.orderBy());
        limit = spec.limit() <= 0 ? DEFAULT_PAGE : spec.limit();
        offset = Math.max(0, spec.offset());
    }

    /** Fields or link paths to show, each named in the result as written: {@code "customer.region"}. */
    public BaobabQuery select(String... fields) {
        for (String field : fields) columns.add(new Column(field, field, null));
        return this;
    }

    /** A calculated column, such as {@code formula("net", "total - discount")}. See {@link QueryFormula} for what a formula may use. */
    public BaobabQuery formula(String as, String expression) {
        columns.add(new Column(as, expression, null));
        return this;
    }

    /**
     * Keeps records where {@code field} (or a link path such as {@code "customer.region"}) compares to {@code value}:
     * {@code = != > >= < <=}, {@code like} (ignores case, {@code %} matches anything), {@code in} (a list),
     * {@code under} and {@code under or self} (below a record of a tree; also spelled {@code descendant of}),
     * {@code is} with {@code "set"} or {@code "not set"}, and {@code empty or >} / {@code empty or >=} for open-ended
     * values such as an end date that is empty or still ahead.
     */
    public BaobabQuery where(String field, String operator, Object value) {
        String spelled = operator == null ? "" : operator.trim().toLowerCase(java.util.Locale.ROOT);
        if (spelled.equals("is")) {
            String state = value == null ? "" : value.toString().trim().toLowerCase(java.util.Locale.ROOT);
            if (!state.equals("set") && !state.equals("not set")) throw new BaobabValidationException("Use \"set\" or \"not set\" with is.");
            where.add(new FilterCriterion(field, state.equals("set") ? SqlFilterOperator.NE : SqlFilterOperator.EQ, null));
            return this;
        }
        if (spelled.equals("empty or >") || spelled.equals("empty or >=")) {
            // Open-ended values, such as an end date that is empty or still ahead: "still current".
            where.add(FilterCriterion.anyOf(List.of(new FilterCriterion(field, SqlFilterOperator.EQ, null)),
                    List.of(new FilterCriterion(field, spelled.endsWith(">=") ? SqlFilterOperator.GTE : SqlFilterOperator.GT, value))));
            return this;
        }
        SqlFilterOperator op = OPERATORS.get(spelled);
        if (op == null) {
            throw new BaobabValidationException("Unknown operator \"" + operator + "\". Use one of: " + String.join(" ", OPERATORS.keySet()));
        }
        where.add(new FilterCriterion(field, op, value));
        return this;
    }

    private static final Map<String, SqlFilterOperator> OPERATORS = new java.util.LinkedHashMap<>();
    static {
        OPERATORS.put("=", SqlFilterOperator.EQ);
        OPERATORS.put("!=", SqlFilterOperator.NE);
        OPERATORS.put(">", SqlFilterOperator.GT);
        OPERATORS.put(">=", SqlFilterOperator.GTE);
        OPERATORS.put("<", SqlFilterOperator.LT);
        OPERATORS.put("<=", SqlFilterOperator.LTE);
        OPERATORS.put("like", SqlFilterOperator.ILIKE);
        OPERATORS.put("in", SqlFilterOperator.IN);
        OPERATORS.put("under", SqlFilterOperator.DESCENDANT_OF);
        OPERATORS.put("under or self", SqlFilterOperator.DESCENDANT_OF_OR_SELF);
        OPERATORS.put("descendant of", SqlFilterOperator.DESCENDANT_OF);
        OPERATORS.put("descendant of or self", SqlFilterOperator.DESCENDANT_OF_OR_SELF);
    }

    public BaobabQuery where(FilterCriterion criterion) {
        where.add(criterion);
        return this;
    }

    /** One row per distinct value of these columns, named as selected; a field or path not yet selected is added. */
    public BaobabQuery groupBy(String... names) {
        for (String name : names) {
            if (columns.stream().noneMatch(column -> column.as().equals(name))) {
                columns.add(new Column(name, name, null));
            }
            groupBy.add(name);
        }
        return this;
    }

    /** The number of records, named {@code as}. */
    public BaobabQuery count(String as) {
        columns.add(new Column(as, "*", Aggregate.COUNT));
        return this;
    }

    public BaobabQuery count() {
        return count("count");
    }

    /** The number of different values of {@code expression}. */
    public BaobabQuery countDistinct(String expression, String as) {
        return aggregate(Aggregate.COUNT_DISTINCT, expression, as);
    }

    /** The sum of a number field, path or formula, named {@code as}. */
    public BaobabQuery sum(String expression, String as) {
        return aggregate(Aggregate.SUM, expression, as);
    }

    /** The sum, named {@code sum_<field>}. */
    public BaobabQuery sum(String field) {
        return sum(field, "sum_" + field.replaceAll("[^A-Za-z0-9_]+", "_"));
    }

    public BaobabQuery avg(String expression, String as) {
        return aggregate(Aggregate.AVG, expression, as);
    }

    public BaobabQuery min(String expression, String as) {
        return aggregate(Aggregate.MIN, expression, as);
    }

    public BaobabQuery max(String expression, String as) {
        return aggregate(Aggregate.MAX, expression, as);
    }

    public BaobabQuery aggregate(Aggregate aggregate, String expression, String as) {
        columns.add(new Column(as, expression, aggregate));
        return this;
    }

    /** Sorts by a column, named by its {@code as}. Ties keep a stable order, so pages never repeat or skip rows. */
    public BaobabQuery orderBy(String column, boolean descending) {
        orderBy.add(new Order(column, descending));
        return this;
    }

    public BaobabQuery orderBy(String column) {
        return orderBy(column, false);
    }

    /** At most this many rows, {@value #MAX_PAGE} at most; {@value #DEFAULT_PAGE} when not set. */
    public BaobabQuery limit(int limit) {
        // A limit is a request: 0 or less is the default, more than MAX_PAGE is MAX_PAGE. Read more with pageAfter or each.
        this.limit = limit < 1 ? DEFAULT_PAGE : Math.min(limit, MAX_PAGE);
        return this;
    }

    public BaobabQuery offset(int offset) {
        this.offset = Math.max(0, offset);
        return this;
    }

    /** The page {@code number} (from 1) of {@code size} rows. */
    public BaobabQuery page(int number, int size) {
        limit(size);
        return offset((Math.max(1, number) - 1) * size);
    }

    /**
     * A page of rows and where the next one starts. {@code next} is the last row's id, to pass back to
     * {@link #pageAfter}; {@code more} is false on the last page. Rows always include {@code id}.
     */
    public record QueryPage(List<Map<String, Object>> rows, String next, boolean more) {
    }

    /**
     * The {@code size} rows after {@code after} (null for the first page), in id order: a cursor page, as for a
     * "load more" list or an integration reading everything. Unlike {@link #page(int, int)} it stays right while
     * records are added, and page 5,000 costs the same as page 1. Not for grouped queries.
     *
     * <pre>{@code
     * QueryPage page = Baobab.query("Invoice").select("name", "customer", "total")
     *         .where("status", "=", "Overdue").pageAfter(cursor, 50);
     * show(page.rows());
     * cursor = page.more() ? page.next() : null;     // send it back for the next 50
     * }</pre>
     */
    public QueryPage pageAfter(String after, int size) {
        if (!groupBy.isEmpty() || columns.stream().anyMatch(column -> column.aggregate() != null))
            throw new BaobabValidationException("pageAfter reads rows; a grouped or totalled query uses limit and offset.");
        int page = com.baobab.core.persistence.BaobabPages.size(size);
        List<Column> picked = new ArrayList<>(columns);
        if (picked.stream().noneMatch(column -> "id".equals(column.as()))) picked.add(new Column("id", "id", null));
        List<FilterCriterion> filters = new ArrayList<>(where);
        if (after != null && !after.isBlank())
            filters.add(new FilterCriterion("id", com.baobab.core.persistence.SqlFilterOperator.GT, java.util.UUID.fromString(after)));
        List<Map<String, Object>> rows = queries.rows(new Spec(documentType, picked, filters, List.of(), List.of(new Order("id", false)), page, 0));
        String next = rows.isEmpty() ? null : String.valueOf(rows.get(rows.size() - 1).get("id"));
        return new QueryPage(rows, rows.size() < page ? null : next, rows.size() >= page);
    }

    /**
     * Every matching row, {@code size} at a time, handed to {@code page} one page after another; returns how many.
     * Memory holds one page, however many rows match. For work in the request over a set you expect to be modest; for
     * large or slow work use {@code Baobab.batches()}, which keeps its place across restarts.
     *
     * <pre>{@code
     * long checked = Baobab.query("RolePermission").select("document_type", "has_write")
     *         .where("role", "=", roleId).each(200, rows -> rows.forEach(this::check));
     * }</pre>
     */
    public long each(int size, Consumer<List<Map<String, Object>>> page) {
        String after = null;
        long seen = 0;
        while (true) {
            QueryPage next = pageAfter(after, size);
            if (!next.rows().isEmpty()) page.accept(next.rows());
            seen += next.rows().size();
            if (!next.more()) return seen;
            after = next.next();
        }
    }

    /** The rows of this page, each column named by its {@code as}. */
    public List<Map<String, Object>> rows() {
        return queries.rows(spec());
    }

    public Optional<Map<String, Object>> first() {
        return rows().stream().findFirst();
    }

    /** How many rows the query has across every page: records, or groups when grouped. */
    /**
     * Checks the query against the database without running it, so a formula such as {@code upper(due_date)} or a
     * sum of text fails now with the database's reason instead of when someone opens the report.
     */
    public void check() {
        queries.check(spec());
    }

    public long total() {
        return queries.count(spec());
    }

    /** The totalled columns over every matching record, ignoring groups and pages: one row. */
    public Map<String, Object> totals() {
        return queries.totals(spec());
    }

    /** Every row, in order, a piece at a time, without holding them all in memory; for exports and background jobs. */
    public long stream(Consumer<Map<String, Object>> row) {
        return queries.stream(spec(), row);
    }

    /** The SQL this query runs and its parameters, to read or log; it runs only through this builder. */
    public ListQueryPlan sql() {
        return queries.plan(spec()).query();
    }

    /** The query as plain data, to save in a report or send over REST. */
    public Spec spec() {
        return new Spec(documentType, columns, where, groupBy, orderBy, limit, offset);
    }
}
