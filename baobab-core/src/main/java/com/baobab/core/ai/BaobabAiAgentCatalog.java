package com.baobab.core.ai;

import java.util.List;
import java.util.Optional;

/**
 * Agents that are not Spring beans, looked up when a chat starts or continues: for example agents defined as
 * records per workspace, or sub-agents an app composes from others. Bean agents with the same id win.
 */
public interface BaobabAiAgentCatalog {
    /** The agents this catalog offers in the current workspace. */
    List<BaobabAiAgent> agents();

    /** One agent by id; override when listing every agent is expensive. */
    default Optional<BaobabAiAgent> find(String id) {
        return agents().stream().filter(agent -> agent.id().equals(id)).findFirst();
    }
}
