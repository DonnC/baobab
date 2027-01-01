package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabFieldValues;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Checks a Letterhead on every save: a title used once, parts within {@value Letterheads#MAX_PART} characters, one default. */
@Component
class LetterheadRules {

    private final DocumentService<BaobabDocument> documents;

    LetterheadRules(@Lazy DocumentService<BaobabDocument> documents) {
        this.documents = documents;
    }

    @BaobabHook(resource = BaobabConstants.Resources.LETTERHEAD, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument letterhead = context.document();
        if (letterhead == null) return;
        String title = text(letterhead, "title").trim();
        if (title.isEmpty()) throw new BaobabValidationException("Title: give the letterhead a name people will pick.");
        for (String part : List.of("header", "footer")) {
            if (text(letterhead, part).length() > Letterheads.MAX_PART) {
                throw new BaobabValidationException((part.equals("header") ? "Header" : "Footer") + " is longer than "
                        + Letterheads.MAX_PART + " characters. Put the logo in Branding and place it with {logo}.");
            }
        }
        for (BaobabDocument other : others(context, "title", title)) {
            if (!Objects.equals(other.getName(), letterhead.getName())) {
                throw new BaobabValidationException("Title: there is already a letterhead called " + title + ".");
            }
        }
        if (!BaobabFieldValues.isTruthy(letterhead.fieldValue("is_default"))) return;
        for (BaobabDocument other : others(context, "is_default", true)) {
            if (!Objects.equals(other.getName(), letterhead.getName())) {
                throw new BaobabValidationException("Default: " + text(other, "title") + " is already the default letterhead. Untick Default there first.");
            }
        }
    }

    private List<BaobabDocument> others(HookContext context, String field, Object value) {
        return TenantContext.callAs(TenantContext.system(context.tenantId()), () -> documents.getList(BaobabConstants.Resources.LETTERHEAD,
                List.of(new FilterCriterion(field, SqlFilterOperator.EQ, value)), 2, 0));
    }

    private static String text(BaobabDocument record, String field) {
        Object value = record.fieldValue(field);
        return value == null ? "" : String.valueOf(value);
    }
}
