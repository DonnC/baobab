package com.baobab.server.notification;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Preview and the built-in source for the Email Layout form. Both need read access to Email Layout. */
@RestController
@RequestMapping("/api/notifications/email-layout")
public class EmailLayoutController {
    private final EmailLayoutService layouts;
    private final BaobabSecurityService security;

    public EmailLayoutController(EmailLayoutService layouts, BaobabSecurityService security) {
        this.layouts = layouts;
        this.security = security;
    }

    /** A sample email in the given (possibly unsaved) layout and footer; an empty layout previews the built-in one. */
    @PostMapping("/preview")
    public Map<String, Object> preview(@RequestBody(required = false) Map<String, Object> body) {
        requireRead();
        String html = body == null || body.get("html") == null ? null : body.get("html").toString();
        String footer = body == null || body.get("footer") == null ? null : body.get("footer").toString();
        return Map.of("html", layouts.preview(html, footer));
    }

    /** The layout Baobab ships, to start a workspace's own from. */
    @GetMapping("/default")
    public Map<String, Object> builtIn() {
        requireRead();
        return Map.of("html", layouts.defaultLayout());
    }

    private void requireRead() {
        if (!security.hasDocumentPermission(BaobabConstants.Resources.EMAIL_LAYOUT, "READ"))
            throw new BaobabPermissionDeniedException("You need read access to Email Layout.");
    }
}
