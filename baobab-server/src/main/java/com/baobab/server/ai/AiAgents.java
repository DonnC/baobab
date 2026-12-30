package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiAgent;
import com.baobab.core.ai.BaobabAiAgentCatalog;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.document.AiConversation;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** The agents a chat can be started with: beans first, then catalog agents whose ids are not taken. */
@Component
class AiAgents {
    private final Map<String, BaobabAiAgent> beans = new TreeMap<>();
    private final ObjectProvider<BaobabAiAgentCatalog> catalogs;

    AiAgents(List<BaobabAiAgent> beans, ObjectProvider<BaobabAiAgentCatalog> catalogs) {
        this.catalogs = catalogs;
        beans.forEach(agent -> {
            if (agent.id() == null || !agent.id().matches("[a-z0-9][a-z0-9._-]{0,63}")) {
                throw new IllegalStateException("Assistant agent ids are lower-case letters, digits, dots, dashes and underscores: " + agent.id());
            }
            if (this.beans.putIfAbsent(agent.id(), agent) != null) throw new IllegalStateException("Two assistant agents are named " + agent.id());
        });
    }

    List<BaobabAiAgent> all() {
        Map<String, BaobabAiAgent> all = new LinkedHashMap<>(beans);
        catalogs.orderedStream().forEach(catalog -> catalog.agents().forEach(agent -> all.putIfAbsent(agent.id(), agent)));
        return List.copyOf(all.values());
    }

    /** The conversation's agent, refused when it is unknown or not for this user here. */
    BaobabAiAgent of(AiConversation conversation, BaobabAiToolContext context) {
        String id = conversation.getAgent() == null || conversation.getAgent().isBlank() ? BaobabAiAgent.DEFAULT : conversation.getAgent();
        return find(id, context);
    }

    /** The agent {@code id}, refused when it is unknown or not for this user here. */
    BaobabAiAgent find(String id, BaobabAiToolContext context) {
        BaobabAiAgent agent = beans.get(id);
        if (agent == null) {
            agent = catalogs.orderedStream().map(catalog -> catalog.find(id)).flatMap(Optional::stream).findFirst()
                    .orElseThrow(() -> new BaobabValidationException("There is no assistant agent named " + id + "."));
        }
        if (!agent.available(context)) throw new BaobabPermissionDeniedException("You may not use the " + agent.label() + " agent here.");
        return agent;
    }
}
