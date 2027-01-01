package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.print.BaobabPrinting;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Print Layout records, read as the system: anyone who may read a record may print it with any enabled layout for its
 * type, without needing access to the layouts themselves. A type has at most {@value #MAX_PER_TYPE} layouts offered.
 */
@Component
class PrintLayouts {

    static final int MAX_PER_TYPE = 50;

    /** One saved layout; {@link #FORM} is the record's own form, printed on A4 with 15 mm margins. */
    record Saved(String title, boolean isDefault, String paper, String orientation, int margin,
                 String header, String body, String footer, String styles, String design, String letterhead, String id) {
        static final Saved FORM = new Saved(null, false, "A4", "portrait", 15, "", "", "", "", "", "", null);
    }

    private final DocumentService<BaobabDocument> documents;

    PrintLayouts(DocumentService<BaobabDocument> documents) {
        this.documents = documents;
    }

    /** Enabled layouts for {@code documentType}, the default first, then by title. */
    List<Saved> forType(String documentType) {
        String workspace = TenantContext.requireTenantId();
        List<BaobabDocument> found = TenantContext.callAs(TenantContext.system(workspace), () -> documents.getList(
                BaobabConstants.Resources.PRINT_LAYOUT,
                List.of(new FilterCriterion("document_type", SqlFilterOperator.EQ, documentType),
                        new FilterCriterion("enabled", SqlFilterOperator.EQ, true)),
                MAX_PER_TYPE, 0));
        return found.stream().map(PrintLayouts::saved)
                .sorted(Comparator.comparing((Saved layout) -> !layout.isDefault()).thenComparing(Saved::title, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** The layout with this title or record id, the type's default when blank, or none (the form's own) for "form" or no default. */
    Optional<Saved> choose(String documentType, String title) {
        List<Saved> offered = forType(documentType);
        if (title == null || title.isBlank()) return offered.stream().filter(Saved::isDefault).findFirst();
        if (isForm(title)) return Optional.empty();
        return Optional.of(offered.stream().filter(layout -> layout.title().equalsIgnoreCase(title.trim()) || title.trim().equals(layout.id())).findFirst()
                .orElseThrow(() -> new BaobabNotFoundException("Print layout", title)));
    }

    /** "form" or "From the form": the record's own form, whatever the default. */
    static boolean isForm(String title) {
        return title != null && (title.trim().equalsIgnoreCase(BaobabPrinting.FORM) || title.trim().equalsIgnoreCase("From the form"));
    }

    private static Saved saved(BaobabDocument record) {
        String paper = text(record, "paper");
        String orientation = text(record, "orientation").toLowerCase(Locale.ROOT);
        Object margin = record.fieldValue("margin_mm");
        int millimetres = margin instanceof Number number ? number.intValue() : 15;
        return new Saved(text(record, "title"), BaobabFieldValues.isTruthy(record.fieldValue("is_default")),
                PrintService.PAPERS.contains(paper) ? paper : "A4",
                orientation.equals("landscape") ? "landscape" : "portrait",
                Math.max(5, Math.min(40, millimetres)),
                text(record, "header"), text(record, "body"), text(record, "footer"), text(record, "styles"), text(record, "design"),
                text(record, "letterhead"), record.getName());
    }

    private static String text(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        return value == null ? "" : String.valueOf(value);
    }
}
