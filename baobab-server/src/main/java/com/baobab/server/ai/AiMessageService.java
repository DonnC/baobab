package com.baobab.server.ai;

import com.baobab.core.document.AiMessage;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import org.springframework.stereotype.Service;

/** Messages of assistant conversations, written only by the assistant. */
@Service
public class AiMessageService extends DocumentService<AiMessage> {
    public AiMessageService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, AiMessage.class);
    }
}
