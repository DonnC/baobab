package com.baobab.server.ai;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Assistant conversations are private: through the document API everyone, administrators included, reaches only
 * the conversations and messages they own. Administrators see usage totals through {@code /api/ai/usage}.
 */
@Component
public class AiConversationScope implements BaobabRecordScope {
    @Override
    public List<FilterCriterion> conditions(String documentType) {
        if (!BaobabConstants.Resources.AI_CONVERSATION.equals(documentType)
                && !BaobabConstants.Resources.AI_MESSAGE.equals(documentType)) {
            return List.of();
        }
        String user = TenantContext.current().map(execution -> execution.userId()).orElse("");
        return List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, user));
    }
}
