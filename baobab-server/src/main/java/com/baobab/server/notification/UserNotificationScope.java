package com.baobab.server.notification;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * An inbox and notification preferences are private: through the document API everyone, administrators included, sees
 * only their own.
 */
@Component
public class UserNotificationScope implements BaobabRecordScope {
    @Override
    public List<FilterCriterion> conditions(String documentType) {
        if (!BaobabConstants.Resources.USER_NOTIFICATION.equals(documentType)
                && !BaobabConstants.Resources.NOTIFICATION_PREFERENCE.equals(documentType)) {
            return List.of();
        }
        String user = TenantContext.current().map(execution -> execution.userId()).orElse("");
        return List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, user));
    }
}
