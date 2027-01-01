package com.baobab.server.print;

import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.ShippedRecords;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Adds the print layouts apps ship ({@code baobab/print-layouts/*.printlayout.json}, keyed by {@code layout_key}) and
 * updates copies nobody edited, as shipped web pages are. A copy edited in Desk is kept and the newer one logged.
 */
@Component
public class PrintLayoutBootstrapper implements ApplicationRunner {

    static final ShippedRecords.Kind KIND = new ShippedRecords.Kind(BaobabConstants.Resources.PRINT_LAYOUT, "layout_key", "print layout",
            List.of("title", "document_type", "paper", "orientation", "margin_mm", "header", "body", "footer", "styles", "design"),
            List.of("design"), Map.of("enabled", true), List.of("is_default", "enabled"));
    private static final String PATTERN = "classpath*:/baobab/print-layouts/*.printlayout.json";

    private final ShippedRecords shipped;
    private final WorkspaceAppResourceLoader appResources;

    public PrintLayoutBootstrapper(ShippedRecords shipped, WorkspaceAppResourceLoader appResources) {
        this.shipped = shipped;
        this.appResources = appResources;
    }

    @Override
    public void run(ApplicationArguments args) {
        shipped.seed(KIND, shipped.read(KIND, PATTERN, appResources.loadInstalledAppPrintLayouts()));
    }
}
