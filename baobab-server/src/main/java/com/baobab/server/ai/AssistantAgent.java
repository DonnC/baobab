package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiAgent;
import org.springframework.stereotype.Component;

/** Baobab's own assistant: every tool, by policy, and no extra guidance. Other agents name the tools they use. */
@Component
class AssistantAgent implements BaobabAiAgent {
    public String id() { return DEFAULT; }
    public String label() { return "Assistant"; }
    public String description() { return "Baobab's assistant for using, building and running apps."; }
    public boolean offers(String tool) { return true; }
}
