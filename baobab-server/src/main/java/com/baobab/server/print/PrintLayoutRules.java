package com.baobab.server.print;

import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.utils.BaobabFieldValues;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * Checks a Print Layout on every save: a known document that is not table rows, a title its document uses once, at
 * most one default per document, known paper, a margin of 5 to 40 mm, and templates that compile in the sandbox.
 */
@Component
class PrintLayoutRules {

    private static final int MAX_PART = 200_000;

    private final BResourceRegistry registry;
    private final DocumentService<BaobabDocument> documents;
    private final PrintService printing;
    private final PrintDesign design;

    PrintLayoutRules(BResourceRegistry registry, @Lazy DocumentService<BaobabDocument> documents, @Lazy PrintService printing,
            @Lazy PrintDesign design) {
        this.design = design;
        this.registry = registry;
        this.documents = documents;
        this.printing = printing;
    }

    @BaobabHook(resource = BaobabConstants.Resources.PRINT_LAYOUT, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument layout = context.document();
        if (layout == null) return;
        String title = text(layout, "title").trim();
        String type = text(layout, "document_type").trim();
        if (title.isEmpty()) throw new BaobabValidationException("Title: give the layout a name people will pick.");
        if (registry.find(type).isEmpty() || registry.isTableRows(type)) {
            throw new BaobabValidationException("Document: " + (type.isEmpty() ? "choose the document this layout prints." : type + " is not a document that prints."));
        }
        String paper = text(layout, "paper");
        if (!paper.isEmpty() && !PrintService.PAPERS.contains(paper)) throw new BaobabValidationException("Paper: choose A4, A5, Letter, Legal, Receipt 80mm or Receipt 58mm.");
        Object margin = layout.fieldValue("margin_mm");
        if (margin instanceof Number number && (number.intValue() < 5 || number.intValue() > 40)) {
            throw new BaobabValidationException("Margin (mm): use 5 to 40.");
        }
        for (String part : List.of("header", "body", "footer", "styles")) {
            if (text(layout, part).length() > MAX_PART) {
                throw new BaobabValidationException(part.substring(0, 1).toUpperCase() + part.substring(1) + " is longer than " + MAX_PART + " characters.");
            }
        }
        if (text(layout, "styles").contains("</")) throw new BaobabValidationException("Styles: write CSS only, without HTML tags.");
        if (PrintLayouts.isForm(title)) throw new BaobabValidationException("Title: \"" + title + "\" is kept for printing from the form; choose another title.");
        printing.check(text(layout, "header"), text(layout, "body"), text(layout, "footer"));
        if (text(layout, "design").length() > MAX_PART) throw new BaobabValidationException("Design is longer than " + MAX_PART + " characters.");
        try {
            design.check(type, text(layout, "design"));
            printing.checkDesign(text(layout, "design"));
        } catch (BaobabPrintException wrong) {
            throw new BaobabValidationException("Design: " + wrong.getMessage());
        }
        boolean asDefault = BaobabFieldValues.isTruthy(layout.fieldValue("is_default")) && enabled(layout);
        List<BaobabDocument> sameType = TenantContext.callAs(TenantContext.system(context.tenantId()), () -> documents.getList(
                BaobabConstants.Resources.PRINT_LAYOUT, List.of(new FilterCriterion("document_type", SqlFilterOperator.EQ, type)),
                PrintLayouts.MAX_PER_TYPE + 1, 0));
        for (BaobabDocument other : sameType) {
            if (Objects.equals(other.getName(), layout.getName())) continue;
            if (text(other, "title").trim().equalsIgnoreCase(title)) {
                throw new BaobabValidationException("Title: " + type + " already has a layout called " + title + ".");
            }
            if (asDefault && BaobabFieldValues.isTruthy(other.fieldValue("is_default")) && enabled(other)) {
                throw new BaobabValidationException("Default: " + text(other, "title") + " is already the default for " + type
                        + ". Untick Default there first.");
            }
        }
        if (context.oldDocument() == null && sameType.size() >= PrintLayouts.MAX_PER_TYPE) {
            throw new BaobabValidationException(type + " already has " + PrintLayouts.MAX_PER_TYPE + " layouts; remove one first.");
        }
    }

    private static String text(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        return value == null ? "" : String.valueOf(value);
    }

    /** Unset counts as enabled, as the field's default. */
    private static boolean enabled(BaobabDocument layout) {
        Object value = layout.fieldValue("enabled");
        return value == null || BaobabFieldValues.isTruthy(value);
    }
}
