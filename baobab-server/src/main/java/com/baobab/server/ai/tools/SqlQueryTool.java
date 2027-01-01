package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabSecretUtils;
import com.baobab.server.ai.AiConversationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Read-only SQL for people trusted with it. SQL bypasses record scopes and field rules, so it needs the
 * {@code run_sql} action on AI Conversation (no role has it by default), and the user allows each query.
 *
 * <p>Only one {@code SELECT} or {@code WITH} statement runs, on a read-only connection that is rolled back, with a
 * {@value #TIMEOUT_SECONDS}s timeout and at most {@value #MAX_ROWS} rows. Every query is audited with its text.</p>
 *
 * <p>Checking SQL text cannot make a database account safe, so the tool runs only on a connection the deployment
 * gives it ({@code baobab.ai.sql.url}, {@code username}, {@code password}): a database account limited to what its
 * people may read, never the application's own. It is never offered on H2, whose functions read files and run code,
 * and only in the one workspace that account is for ({@code baobab.ai.sql.workspace}, default {@code default}).</p>
 */
@Component
public class SqlQueryTool implements BaobabAiTool {
    static final int MAX_ROWS = 200;
    static final int TIMEOUT_SECONDS = 15;
    private static final Pattern WRITE = Pattern.compile("(?i)\\b(insert|update|delete|merge|upsert|drop|alter|create|truncate|grant|revoke|"
            + "into|copy|call|exec|execute|do|set|reset|lock|vacuum|analyze|cluster|reindex|refresh|comment|listen|notify|"
            + "prepare|deallocate|discard|load|import|backup|shutdown|runscript|script)\\b");

    private final JdbcTemplate jdbc;
    private final BaobabSecurityService security;
    private final String workspace;

    @Autowired
    public SqlQueryTool(Environment env, BaobabSecurityService security) {
        this(connection(env.getProperty("baobab.ai.sql.url", ""), env.getProperty("baobab.ai.sql.username", ""),
                env.getProperty("baobab.ai.sql.password", "")), security, env.getProperty("baobab.ai.sql.workspace", "default"));
    }

    SqlQueryTool(JdbcTemplate jdbc, BaobabSecurityService security, String workspace) {
        this.jdbc = jdbc;
        this.security = security;
        this.workspace = workspace;
    }

    /** The deployment's own connection for SQL, or null when there is none or it is H2. */
    static JdbcTemplate connection(String url, String username, String password) {
        if (url == null || url.isBlank() || url.trim().toLowerCase(Locale.ROOT).startsWith("jdbc:h2:")) return null;
        var source = new DriverManagerDataSource(url.trim(), username, password);
        return new JdbcTemplate(source);
    }

    public String name() { return "run_sql_query"; }

    public String description() {
        return "Run one read-only SQL query (SELECT or WITH) on the database and get at most 200 rows. Tables are "
                + "tab<DocumentName> (see describe_document_type); fields stored as jsonb live in additional_data "
                + "(PostgreSQL: additional_data->>'field'). Filter tenant_id = the current workspace. The user "
                + "sees the SQL and must allow it. Prefer search_records unless SQL is really needed.";
    }

    public Map<String, Object> inputSchema() {
        return AiSchemas.object(List.of("sql"), "sql", AiSchemas.string("One SELECT or WITH statement"),
                "purpose", AiSchemas.string("Why, in a few words, shown to the user"));
    }

    @Override
    public boolean available(BaobabAiToolContext context) {
        return jdbc != null && workspace.equals(TenantContext.current().map(e -> e.tenantId()).orElse(null))
                && security.hasDocumentPermission(BaobabConstants.Resources.AI_CONVERSATION, AiConversationService.RUN_SQL);
    }

    @Override
    public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
        String sql = AiSchemas.requireText(input, "sql");
        String purpose = AiSchemas.text(input, "purpose");
        return new BaobabAiApproval(BaobabAiApproval.Kind.SQL, null, purpose == null ? "Run a read-only SQL query" : purpose,
                Map.of("sql", sql));
    }

    public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
        if (!available(context)) throw new BaobabPermissionDeniedException("Not permitted to run SQL through the assistant");
        String sql = check(AiSchemas.requireText(input, "sql"));
        return jdbc.execute((Connection connection) -> {
            boolean readOnly = connection.isReadOnly();
            boolean autoCommit = connection.getAutoCommit();
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(TIMEOUT_SECONDS);
                statement.setMaxRows(MAX_ROWS + 1);
                try (ResultSet rows = statement.executeQuery(sql)) {
                    return rows(rows);
                }
            } finally {
                connection.rollback();
                connection.setAutoCommit(autoCommit);
                connection.setReadOnly(readOnly);
            }
        });
    }

    /** Accepts one SELECT or WITH statement without write keywords; returns it without a trailing semicolon. */
    static String check(String sql) {
        String statement = sql.strip();
        if (statement.endsWith(";")) statement = statement.substring(0, statement.length() - 1).strip();
        String code = statement.replaceAll("'(?:[^']|'')*'", "''").replaceAll("\"(?:[^\"]|\"\")*\"", "\"\"");
        if (code.contains(";")) throw new BaobabValidationException("Only one SQL statement can run at a time.");
        if (code.contains("--") || code.contains("/*")) throw new BaobabValidationException("Remove comments from the SQL.");
        if (!code.matches("(?is)^(select|with)\\b.*")) throw new BaobabValidationException("Only SELECT or WITH queries can run.");
        if (WRITE.matcher(code).find()) throw new BaobabValidationException("The query may only read data.");
        return statement;
    }

    private static Map<String, Object> rows(ResultSet rows) throws SQLException {
        ResultSetMetaData meta = rows.getMetaData();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) columns.add(meta.getColumnLabel(i));
        List<List<Object>> data = new ArrayList<>();
        boolean more = false;
        while (rows.next()) {
            if (data.size() == MAX_ROWS) { more = true; break; }
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= columns.size(); i++) {
                Object value = rows.getObject(i);
                if (value != null && !(value instanceof Number) && !(value instanceof Boolean)) {
                    String text = BaobabSecretUtils.maskText(value.toString());
                    value = text.length() > AiRecords.MAX_VALUE ? text.substring(0, AiRecords.MAX_VALUE) + "… (shortened)" : text;
                }
                row.add(value);
            }
            data.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("workspace", TenantContext.requireTenantId());
        result.put("columns", columns);
        result.put("rows", data);
        if (more) result.put("note", "Only the first " + MAX_ROWS + " rows are shown.");
        return result;
    }
}
