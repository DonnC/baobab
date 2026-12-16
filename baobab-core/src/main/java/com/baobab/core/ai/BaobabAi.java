package com.baobab.core.ai;

import org.springframework.ai.chat.client.ChatClient;

/**
 * The workspace's model for an app's own features, from {@code Baobab.ai()}:
 *
 * <pre>{@code
 * record Triage(String team, int urgency) {}
 *
 * Triage triage = Baobab.ai().client().prompt()
 *         .user("Which team should handle this, and how urgent is it from 1 to 5?\n" + ticket.getDescription())
 *         .call().entity(Triage.class);
 * }</pre>
 *
 * <p>It uses the provider, model and key in AI Settings. The tokens count towards the current user's and the
 * workspace's limits, and a call past a limit is refused.</p>
 */
public interface BaobabAi {

    /** Whether the current workspace has the assistant turned on and a usable model. */
    boolean available();

    /**
     * Spring AI's client on the workspace's model, for the current user and workspace. Ask for one where it is used;
     * do not keep it. Throws {@code BaobabAiException} when {@link #available()} is false.
     */
    ChatClient client();
}
