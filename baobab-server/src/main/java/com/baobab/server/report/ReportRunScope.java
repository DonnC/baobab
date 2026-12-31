package com.baobab.server.report;

import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * People who only run reports see the reports they may run: Query reports on documents they may read, App reports,
 * and SQL reports only with Report's Run SQL reports right. People who may change reports see them all.
 */
@NullMarked
@Component
public class ReportRunScope implements BaobabRecordScope {
    private final BaobabSecurityService security;
    private final BResourceRegistry registry;

    public ReportRunScope(@Lazy BaobabSecurityService security, @Lazy BResourceRegistry registry) {
        this.security = security;
        this.registry = registry;
    }

    @Override
    public List<FilterCriterion> conditions(String documentType) {
        String report = BaobabConstants.Resources.REPORT;
        if (!report.equals(documentType) || security.hasDocumentPermission(report, BaobabRecordAccess.WRITE)) return List.of();
        List<Object> readable = new ArrayList<>();
        registry.listAll().forEach(definition -> {
            if (security.hasDocumentPermission(definition.resourceName(), BaobabRecordAccess.READ)) readable.add(definition.resourceName());
        });
        List<List<FilterCriterion>> runnable = new ArrayList<>();
        runnable.add(List.of(new FilterCriterion("source", SqlFilterOperator.EQ, ReportDefinition.APP)));
        if (!readable.isEmpty()) {
            runnable.add(List.of(new FilterCriterion("source", SqlFilterOperator.EQ, ReportDefinition.QUERY),
                    new FilterCriterion("document_type", SqlFilterOperator.IN, readable)));
        }
        if (security.hasDocumentPermission(report, ReportService.RUN_SQL)) {
            runnable.add(List.of(new FilterCriterion("source", SqlFilterOperator.EQ, ReportDefinition.SQL)));
        }
        @SuppressWarnings("unchecked")
        List<FilterCriterion>[] groups = runnable.toArray(new List[0]);
        return List.of(FilterCriterion.anyOf(groups));
    }
}
