package com.baobab.server.automation;

import com.baobab.core.security.BaobabSecurityService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Answers Desk when automation is switched off, so people who may use it still see where it lives and
 * that it is off, instead of the link vanishing. Nothing else is served.
 */
@RestController
@RequestMapping(value = "/api/automation", headers = "X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "false", matchIfMissing = true)
class AutomationOffController {
    private final BaobabSecurityService security;

    AutomationOffController(BaobabSecurityService security) {
        this.security = security;
    }

    /** Automation is off on this server: Desk shows how to turn it on to those who could use it. */
    @GetMapping("/overview")
    Map<String, Object> overview() {
        return Map.of("enabled", false, "read", AutomationAuthorization.reads() || security.hasAuthoringAccess(), "operate", false);
    }
}
