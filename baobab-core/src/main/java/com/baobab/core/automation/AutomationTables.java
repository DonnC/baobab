package com.baobab.core.automation;

import java.sql.DatabaseMetaData;
import java.util.Locale;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The two automation tables that are also documents, named like every document's table ({@code tab} and the
 * document name) and written the way the document layer writes them: quoted on PostgreSQL, bare elsewhere.
 * The engine's other tables are its own working tables and keep their {@code baobab_automation_} names.
 */
record AutomationTables(String runs, String bots) {

    static AutomationTables of(JdbcTemplate jdbc) {
        Boolean postgres = jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            DatabaseMetaData meta = connection.getMetaData();
            return meta.getDatabaseProductName().toLowerCase(Locale.ROOT).contains("postgres");
        });
        return Boolean.TRUE.equals(postgres)
                ? new AutomationTables("\"tabAutomationRun\"", "\"tabAutomationBot\"")
                : new AutomationTables("tabAutomationRun", "tabAutomationBot");
    }
}
