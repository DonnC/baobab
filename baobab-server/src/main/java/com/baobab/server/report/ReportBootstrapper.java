package com.baobab.server.report;

import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.ShippedRecords;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Adds the reports apps ship ({@code baobab/reports/*.report.json}, keyed by {@code report_key}) and updates copies
 * nobody edited, as shipped print layouts are. In a file, {@code query} and {@code filters} may be written as JSON.
 */
@Component
public class ReportBootstrapper implements ApplicationRunner {

    static final ShippedRecords.Kind KIND = new ShippedRecords.Kind(BaobabConstants.Resources.REPORT, "report_key", "report",
            List.of("title", "source", "document_type", "app_report", "description", "query", "sql", "filters"),
            List.of("query", "filters"), Map.of("enabled", true), List.of("enabled"));
    private static final String PATTERN = "classpath*:/baobab/reports/*.report.json";

    private final ShippedRecords shipped;
    private final WorkspaceAppResourceLoader appResources;

    public ReportBootstrapper(ShippedRecords shipped, WorkspaceAppResourceLoader appResources) {
        this.shipped = shipped;
        this.appResources = appResources;
    }

    @Override
    public void run(ApplicationArguments args) {
        shipped.seed(KIND, shipped.read(KIND, PATTERN, appResources.loadInstalledAppReports()));
    }
}
