package com.baobab.server.report;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.BaobabListFilters;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A Report is checked as it is saved, so it runs when opened: a Query report's columns plan against its document for the
 * person saving it, an SQL report is one read-only SELECT that keeps to the workspace and needs the Write SQL reports
 * right, and an App report names one registered on this server.
 */
@Component
@BaobabActions(document = BaobabConstants.Resources.REPORT,
        value = {ReportService.WRITE_SQL, ReportService.RUN_SQL})
class ReportRules {
    private final ReportService reports;
    private final BaobabQueries queries;
    private final BaobabListFilters listFilters;
    private final BaobabDB db;
    private final BaobabSecurityService security;
    private final ObjectMapper json;

    ReportRules(@Lazy ReportService reports, BaobabQueries queries, BaobabListFilters listFilters, BaobabDB db,
            @Lazy BaobabSecurityService security, ObjectMapper json) {
        this.reports = reports;
        this.queries = queries;
        this.listFilters = listFilters;
        this.db = db;
        this.security = security;
        this.json = json;
    }

    @BaobabHook(resource = BaobabConstants.Resources.REPORT, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument report = context.document();
        if (report == null) return;
        ReportDefinition definition = ReportDefinition.of(report, json);
        switch (definition.source()) {
            case ReportDefinition.QUERY -> {
                if (definition.documentType().isEmpty()) throw new BaobabValidationException("Document: choose what the report reads.");
                ReportDefinition.QueryPart part = definition.query();
                BaobabQuery query = queries.query(new BaobabQuery.Spec(definition.documentType(), part.columns(),
                        definition.fixed(listFilters::parse), part.groupBy(), part.orderBy(), 1, 0));
                definition.filters().forEach(filter -> {
                    if (filter.field() != null && filter.field().contains(".")) query.where(filter.field(), op(filter.operator()), "x");
                });
                query.sql(); // plans it: unknown, hidden or secret fields and bad formulas are refused here
                try {
                    // The database checks names, types and functions without running it: upper(due_date) fails now.
                    reports.checkQuery(definition);
                } catch (BaobabValidationException refused) {
                    throw refused;
                } catch (RuntimeException failed) {
                    throw new BaobabValidationException("Columns: the database can't run this: " + firstLine(failed));
                }
            }
            case ReportDefinition.SQL -> {
                if (!security.hasDocumentPermission(BaobabConstants.Resources.REPORT, ReportService.WRITE_SQL)) {
                    throw new BaobabPermissionDeniedException("SQL reports read the whole workspace, so writing one needs Report's Write SQL reports right.");
                }
                if (definition.sql().isEmpty()) throw new BaobabValidationException("SQL: write the report's SELECT.");
                try {
                    reports.checkSql(definition);
                } catch (BaobabValidationException refused) {
                    throw new BaobabValidationException("SQL: " + refused.getMessage());
                } catch (BaobabConfigurationException unavailable) {
                    throw new BaobabValidationException("SQL: " + unavailable.getMessage());
                } catch (BaobabConflictException busy) {
                    // Setup is under way or too many reports run: worth trying again, not a mistake in the SQL.
                    throw busy;
                } catch (RuntimeException failed) {
                    throw new BaobabValidationException("SQL: the database refused it: " + firstLine(failed));
                }
            }
            case ReportDefinition.APP -> {
                if (!reports.sources().containsKey(definition.appReport())) {
                    throw new BaobabValidationException("App report: choose one of " + String.join(", ", reports.sources().values()) + ".");
                }
            }
            default -> throw new BaobabValidationException("Source: choose Query, SQL or App.");
        }
    }

    private static String op(String operator) {
        return operator == null || operator.isBlank() ? "=" : operator;
    }

    private static String firstLine(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String message = root.getMessage() == null ? failure.getClass().getSimpleName() : root.getMessage();
        int end = message.indexOf('\n');
        return (end < 0 ? message : message.substring(0, end)).trim();
    }
}
