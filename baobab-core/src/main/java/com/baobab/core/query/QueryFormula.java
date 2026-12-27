package com.baobab.core.query;

import com.baobab.core.exception.BaobabValidationException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * A query's formula, turned into SQL the database runs: {@code total - discount}, {@code if(status = "Paid", total, 0)},
 * {@code month(posting_date)}, {@code concat(customer.customer_name, " (", customer.city, ")")}.
 *
 * <p>Fields are named as in a query, link paths included. Text is in double or single quotes, and every literal is
 * bound as a parameter, never pasted into the SQL. There are no loops, variables or custom functions: a formula can
 * only read the fields its query may read.</p>
 *
 * <p>Operators: {@code + - * /} (dividing by zero gives empty), {@code = != < <= > >=}, {@code and}, {@code or},
 * {@code not}. Functions: {@code if}, {@code coalesce}, {@code round}, {@code abs}, {@code concat}, {@code lower},
 * {@code upper}, {@code year}, {@code month}, {@code day}.</p>
 */
final class QueryFormula {
    static final int MAX_LENGTH = 500;
    private static final int MAX_DEPTH = 20;

    /** What a piece of SQL holds, so a formula can tell numbers and dates from text. */
    enum Kind { NUMBER, TEXT, DATE, BOOLEAN }

    /** A piece of SQL, what it holds, and the values to bind for its {@code ?} marks, in order. */
    record Sql(String sql, Kind kind, List<Object> parameters) {
        Sql {
            parameters = List.copyOf(parameters);
        }
    }

    private static final Map<String, int[]> FUNCTIONS = Map.ofEntries(
            Map.entry("if", new int[] {3, 3}), Map.entry("coalesce", new int[] {1, 8}),
            Map.entry("round", new int[] {1, 2}), Map.entry("abs", new int[] {1, 1}),
            Map.entry("concat", new int[] {1, 12}), Map.entry("lower", new int[] {1, 1}),
            Map.entry("upper", new int[] {1, 1}), Map.entry("year", new int[] {1, 1}),
            Map.entry("month", new int[] {1, 1}), Map.entry("day", new int[] {1, 1}));

    private final String text;
    private final Function<String, Sql> fields;
    private final List<Object> parameters = new ArrayList<>();
    private int position;
    private int depth;

    private QueryFormula(String text, Function<String, Sql> fields) {
        this.text = text;
        this.fields = fields;
    }

    /** The SQL for {@code formula}; {@code fields} gives the SQL for each field or link path it names. */
    static Sql compile(String formula, Function<String, Sql> fields) {
        if (formula == null || formula.isBlank()) throw new BaobabValidationException("A formula is empty.");
        if (formula.length() > MAX_LENGTH) {
            throw new BaobabValidationException("A formula may be at most " + MAX_LENGTH + " characters.");
        }
        QueryFormula parser = new QueryFormula(formula, fields);
        String[] sql = new String[1];
        Kind kind = parser.parse(sql);
        return new Sql(sql[0], kind, parser.parameters);
    }

    private Kind parse(String[] out) {
        Node node = or();
        skipSpace();
        if (position < text.length()) throw fail("Unexpected \"" + text.charAt(position) + "\"");
        out[0] = node.sql;
        return node.kind;
    }

    private record Node(String sql, Kind kind) {
    }

    private Node or() {
        Node left = and();
        while (word("or")) {
            Node right = and();
            left = new Node("(" + bool(left) + " OR " + bool(right) + ")", Kind.BOOLEAN);
        }
        return left;
    }

    private Node and() {
        Node left = not();
        while (word("and")) {
            Node right = not();
            left = new Node("(" + bool(left) + " AND " + bool(right) + ")", Kind.BOOLEAN);
        }
        return left;
    }

    private Node not() {
        if (word("not")) return new Node("(NOT " + bool(not()) + ")", Kind.BOOLEAN);
        return comparison();
    }

    private Node comparison() {
        Node left = sum();
        skipSpace();
        for (String operator : List.of("!=", "<=", ">=", "=", "<", ">")) {
            if (text.startsWith(operator, position)) {
                position += operator.length();
                Node right = sum();
                return new Node("(" + left.sql + " " + ("!=".equals(operator) ? "<>" : operator) + " " + right.sql + ")",
                        Kind.BOOLEAN);
            }
        }
        return left;
    }

    private Node sum() {
        Node left = product();
        while (true) {
            skipSpace();
            if (peek('+') || peek('-')) {
                char operator = text.charAt(position++);
                Node right = product();
                left = new Node("(" + number(left) + " " + operator + " " + number(right) + ")", Kind.NUMBER);
            } else {
                return left;
            }
        }
    }

    private Node product() {
        Node left = unary();
        while (true) {
            skipSpace();
            if (peek('*') || peek('/')) {
                char operator = text.charAt(position++);
                Node right = unary();
                left = operator == '*'
                        ? new Node("(" + number(left) + " * " + number(right) + ")", Kind.NUMBER)
                        : new Node("(" + number(left) + " / NULLIF(" + number(right) + ", 0))", Kind.NUMBER);
            } else {
                return left;
            }
        }
    }

    private Node unary() {
        skipSpace();
        if (peek('-')) {
            position++;
            return new Node("(-" + number(unary()) + ")", Kind.NUMBER);
        }
        return primary();
    }

    private Node primary() {
        if (++depth > MAX_DEPTH) throw fail("The formula is nested too deeply");
        try {
            skipSpace();
            if (position >= text.length()) throw fail("The formula ends too soon");
            char c = text.charAt(position);
            if (c == '(') {
                position++;
                Node inner = or();
                expect(')');
                return new Node("(" + inner.sql + ")", inner.kind);
            }
            if (c == '"' || c == '\'') return literal(string(c), Kind.TEXT);
            if (Character.isDigit(c) || c == '.') return literal(numberLiteral(), Kind.NUMBER);
            String name = identifier();
            skipSpace();
            if (peek('(')) return function(name.toLowerCase(Locale.ROOT));
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.equals("null")) return new Node("NULL", Kind.TEXT);
            if (lower.equals("true") || lower.equals("false")) return new Node(lower.toUpperCase(Locale.ROOT), Kind.BOOLEAN);
            Sql field = fields.apply(name);
            parameters.addAll(field.parameters());
            return new Node(field.sql(), field.kind());
        } finally {
            depth--;
        }
    }

    private Node function(String name) {
        int[] arity = FUNCTIONS.get(name);
        if (arity == null) throw fail("Unknown function " + name + "(). Use one of: " + String.join(", ", FUNCTIONS.keySet().stream().sorted().toList()));
        position++;
        List<Node> args = new ArrayList<>();
        skipSpace();
        if (!peek(')')) {
            do {
                args.add(or());
                skipSpace();
            } while (consume(','));
        }
        expect(')');
        if (args.size() < arity[0] || args.size() > arity[1]) {
            throw fail(name + "() takes " + (arity[0] == arity[1] ? arity[0] : arity[0] + " to " + arity[1]) + " values");
        }
        return switch (name) {
            case "if" -> new Node("(CASE WHEN " + bool(args.get(0)) + " THEN " + args.get(1).sql + " ELSE " + args.get(2).sql + " END)",
                    args.get(1).kind);
            case "coalesce" -> new Node("COALESCE(" + String.join(", ", args.stream().map(Node::sql).toList()) + ")", args.get(0).kind);
            case "round" -> new Node("ROUND(" + number(args.get(0)) + ", " + (args.size() == 2 ? integer(args.get(1)) : "0") + ")", Kind.NUMBER);
            case "abs" -> new Node("ABS(" + number(args.get(0)) + ")", Kind.NUMBER);
            case "concat" -> new Node(args.size() == 1 ? "CAST(" + args.get(0).sql + " AS VARCHAR)"
                    : "CONCAT(" + String.join(", ", args.stream().map(Node::sql).toList()) + ")", Kind.TEXT);
            case "lower" -> new Node("LOWER(" + args.get(0).sql + ")", Kind.TEXT);
            case "upper" -> new Node("UPPER(" + args.get(0).sql + ")", Kind.TEXT);
            default -> new Node("EXTRACT(" + name.toUpperCase(Locale.ROOT) + " FROM " + date(args.get(0)) + ")", Kind.NUMBER);
        };
    }

    private String integer(Node node) {
        if (!node.sql.equals("CAST(? AS DECIMAL(30, 10))") || !(parameters.get(parameters.size() - 1) instanceof BigDecimal places)) {
            throw fail("round()'s second value must be a whole number of places, such as 2");
        }
        int value = places.intValue();
        if (value < 0 || value > 10) throw fail("round() keeps 0 to 10 places");
        parameters.remove(parameters.size() - 1);
        return Integer.toString(value);
    }

    private String number(Node node) {
        return node.sql;
    }

    private String date(Node node) {
        if (node.kind == Kind.DATE) return node.sql;
        // A date written in quotes is cast; a text or number field would only fail when a row can't be read as a date.
        if (node.kind == Kind.TEXT && "CAST(? AS VARCHAR(4000))".equals(node.sql)) return "CAST(" + node.sql + " AS DATE)";
        throw fail("year(), month(), day() and date sums need a date field or a date in quotes such as '2026-12-31'");
    }

    private String bool(Node node) {
        return node.kind == Kind.BOOLEAN ? node.sql : "(" + node.sql + " IS NOT NULL)";
    }

    /** A bound value, cast so PostgreSQL knows its type wherever it stands, even inside concat(). */
    private Node literal(Object value, Kind kind) {
        parameters.add(value);
        return new Node(kind == Kind.NUMBER ? "CAST(? AS DECIMAL(30, 10))" : "CAST(? AS VARCHAR(4000))", kind);
    }

    private String string(char quote) {
        StringBuilder value = new StringBuilder();
        position++;
        while (position < text.length() && text.charAt(position) != quote) {
            value.append(text.charAt(position++));
        }
        if (position >= text.length()) throw fail("Text is missing its closing quote");
        position++;
        return value.toString();
    }

    private BigDecimal numberLiteral() {
        int start = position;
        while (position < text.length() && (Character.isDigit(text.charAt(position)) || text.charAt(position) == '.')) position++;
        try {
            return new BigDecimal(text.substring(start, position));
        } catch (NumberFormatException e) {
            throw fail("\"" + text.substring(start, position) + "\" is not a number");
        }
    }

    private String identifier() {
        int start = position;
        while (position < text.length()
                && (Character.isLetterOrDigit(text.charAt(position)) || text.charAt(position) == '_' || text.charAt(position) == '.')) {
            position++;
        }
        if (start == position) throw fail("Unexpected \"" + text.charAt(position) + "\"");
        return text.substring(start, position);
    }

    private boolean word(String keyword) {
        skipSpace();
        int end = position + keyword.length();
        if (text.regionMatches(true, position, keyword, 0, keyword.length())
                && (end >= text.length() || !Character.isLetterOrDigit(text.charAt(end)) && text.charAt(end) != '_')) {
            position = end;
            return true;
        }
        return false;
    }

    private boolean peek(char c) {
        return position < text.length() && text.charAt(position) == c;
    }

    private boolean consume(char c) {
        skipSpace();
        if (peek(c)) {
            position++;
            return true;
        }
        return false;
    }

    private void expect(char c) {
        if (!consume(c)) throw fail("Missing \"" + c + "\"");
    }

    private void skipSpace() {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) position++;
    }

    private BaobabValidationException fail(String message) {
        return new BaobabValidationException("Formula \"" + text + "\": " + message + " (at character " + (position + 1) + ").");
    }
}
