package com.baobab.server.sharing;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Finds active users for screens that name people. Callers check that the current user may ask. */
@Component
public class People {
    private static final List<String> SEARCHED = List.of("email", "display_name", "first_name", "last_name");

    private final GenericDocumentService documents;

    public People(GenericDocumentService documents) {
        this.documents = documents;
    }

    /** Active users other than the current one whose email or name contains {@code query}. */
    public List<BaobabDocument> search(String query, int limit) {
        String text = query == null ? "" : query.trim();
        String me = TenantContext.requireCurrent().userId();
        Map<String, BaobabDocument> found = new LinkedHashMap<>();
        for (String field : SEARCHED) {
            for (BaobabDocument user : documents.getList(BaobabConstants.Resources.USER, text.isEmpty() ? List.of()
                    : List.of(new FilterCriterion(field, SqlFilterOperator.ILIKE, "%" + text + "%")), ListOrder.ascending(field), limit, 0)) {
                if (active(user) && !email(user).equalsIgnoreCase(me)) found.putIfAbsent(user.getId().toString(), user);
            }
            if (text.isEmpty()) break;
        }
        return found.values().stream().limit(limit).toList();
    }

    /** Roles whose name contains {@code query}. */
    public List<BaobabDocument> roles(String query, int limit) {
        String text = query == null ? "" : query.trim();
        return documents.getList(BaobabConstants.Resources.ROLE, text.isEmpty() ? List.of()
                : List.of(new FilterCriterion("role_name", SqlFilterOperator.ILIKE, "%" + text + "%")), ListOrder.ascending("role_name"), limit, 0);
    }

    /** An active user by id or email. */
    public Optional<BaobabDocument> active(String idOrEmail) {
        return documents.getDocument(BaobabConstants.Resources.USER, idOrEmail)
                .or(() -> documents.getList(BaobabConstants.Resources.USER, List.of(new FilterCriterion("email", SqlFilterOperator.EQ,
                        idOrEmail.toLowerCase(Locale.ROOT))), 1, 0).stream().findFirst())
                .filter(People::active);
    }

    public static boolean active(BaobabDocument user) {
        return !Boolean.FALSE.equals(user.fieldValue("enabled")) && !"Disabled".equals(user.fieldValue("status"));
    }

    public static String email(BaobabDocument user) {
        String email = text(user, "email");
        return email.isEmpty() ? user.getName() : email;
    }

    /** The display name, or else the email. */
    public static String label(BaobabDocument user) {
        String name = text(user, "display_name");
        return name.isEmpty() ? email(user) : name;
    }

    private static String text(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        return value == null ? "" : value.toString().trim();
    }
}
