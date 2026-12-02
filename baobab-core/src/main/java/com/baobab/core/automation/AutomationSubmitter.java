package com.baobab.core.automation;

import java.util.Map;

/** Durably accepts a request to start a bot, for {@link AutomationIngressAdapter}s and document triggers. */
public interface AutomationSubmitter {
    /**
     * @param tenant      the tenant the run belongs to
     * @param actor       the user the run acts for; native steps get this user's permissions
     * @param bot         the bot's name
     * @param version     a version, or null for the latest
     * @param businessKey identifies the business operation; the same key for the same bot is accepted once
     * @param origin      the document the run is about and the run that started it, or {@link RunOrigin#NONE}
     * @return the acceptance id, the same for a repeated business key
     */
    String submit(String tenant, String actor, String bot, String version, String businessKey, Map<String, Object> input, RunOrigin origin);
}
