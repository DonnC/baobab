package com.baobab.server.ai;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.AiConversation;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/**
 * Assistant conversations. Using the assistant needs the {@code create} permission on AI Conversation; running
 * read-only SQL through it needs the {@value #RUN_SQL} action, which no role has until an administrator grants it.
 */
@Service
@BaobabActions(AiConversationService.RUN_SQL)
public class AiConversationService extends DocumentService<AiConversation> {
    public static final String RUN_SQL = "run_sql";

    public AiConversationService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, AiConversation.class);
    }
}
