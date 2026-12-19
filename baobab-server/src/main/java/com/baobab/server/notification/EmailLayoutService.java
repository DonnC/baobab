package com.baobab.server.notification;

import com.baobab.core.document.EmailLayout;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.SimpleTemplate;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.branding.BrandingService;
import com.baobab.server.branding.BrandingView;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Wraps every HTML email in the workspace's layout: brand header, subject, the message, a button to open it and a
 * footer. The layout is the workspace's Email Layout record, or the built-in one when the record has none. It is a
 * sandboxed FreeMarker template; a layout that fails is logged and the built-in one is used, so mail still goes out.
 */
@Slf4j
@Service
public class EmailLayoutService extends DocumentService<EmailLayout> {
    public static final String NAME = BaobabConstants.Resources.EMAIL_LAYOUT;
    static final String DEFAULT_LAYOUT_PATH = "baobab/email/layout.html";
    private static final String FALLBACK_COLOUR = "#16895A";

    private final NotificationRenderer renderer;
    private final BrandingService branding;
    private final BaobabNotificationProperties properties;
    private final String defaultLayout;

    public EmailLayoutService(BaobabDB db, BResourceRegistry registry, NotificationRenderer renderer,
                              BrandingService branding, BaobabNotificationProperties properties) {
        super(db, registry, EmailLayout.class);
        this.renderer = renderer;
        this.branding = branding;
        this.properties = properties;
        this.defaultLayout = read(DEFAULT_LAYOUT_PATH);
    }

    /** The layout shipped with Baobab, a starting point for a workspace's own. */
    public String defaultLayout() {
        return defaultLayout;
    }

    @Override
    protected void validate(EmailLayout layout) {
        layout.setFooter(trimmed(layout.getFooter()));
        String html = trimmed(layout.getHtml());
        layout.setHtml(html);
        if (html == null) return;
        if (!html.contains("content")) {
            throw new BaobabValidationException("The layout must place the message with ${content?no_esc}.");
        }
        try {
            renderer.render(NotificationRenderer.FREEMARKER, html, sample(layout.getFooter()), true);
        } catch (BaobabNotificationException broken) {
            throw new BaobabValidationException(broken.getMessage());
        }
    }

    /** The email body as sent: {@code message}'s HTML inside the current workspace's layout. */
    public String wrap(ChannelMessage message) {
        if (message.body() == null || message.body().isBlank()) return message.body();
        EmailLayout layout = current();
        if (Boolean.FALSE.equals(layout.getEnabled())) return message.body();
        Map<String, Object> model = model(message.subject(), message.body(), message.actionUrl(),
                message.recipient() == null ? null : message.recipient().email(), layout.getFooter());
        String source = trimmed(layout.getHtml());
        if (source != null) {
            try {
                return renderer.render(NotificationRenderer.FREEMARKER, source, model, true);
            } catch (RuntimeException broken) {
                log.warn("Email Layout of workspace {} failed, using the built-in layout: {}",
                        message.tenant(), broken.getMessage());
            }
        }
        try {
            return renderer.render(NotificationRenderer.FREEMARKER, defaultLayout, model, true);
        } catch (RuntimeException broken) {
            log.warn("The built-in email layout failed; sending the message without it: {}", broken.getMessage());
            return message.body();
        }
    }

    /** A sample email in {@code draft}'s layout (unsaved values included), for the preview in Desk. */
    public String preview(String html, String footer) {
        String source = trimmed(html) == null ? defaultLayout : html;
        try {
            return renderer.render(NotificationRenderer.FREEMARKER, source, sample(trimmed(footer)), true);
        } catch (BaobabNotificationException broken) {
            throw new BaobabValidationException(broken.getMessage());
        }
    }

    private EmailLayout current() {
        return getDocument(BaobabConstants.Resources.EMAIL_LAYOUT, NAME).orElseGet(EmailLayout::new);
    }

    private Map<String, Object> sample(String footer) {
        String body = "<p>Hi Ann,</p><p>Invoice <b>INV-0042</b> for Harare Hardware was due on 10 December. "
                + "It is still unpaid.</p><p>Thank you.</p>";
        return model("Invoice INV-0042 is overdue", body, "/desk/documents/Invoice/INV-0042", "ann@example.org", footer);
    }

    private Map<String, Object> model(String subject, String body, String actionUrl, String email, String footer) {
        BrandingView brand = branding.resolve(TenantContext.requireTenantId());
        String name = brand.productName() == null || brand.productName().isBlank() ? "Baobab" : brand.productName();
        Map<String, Object> brandModel = new LinkedHashMap<>();
        brandModel.put("name", name);
        brandModel.put("color", brand.brandColor() == null ? FALLBACK_COLOUR : brand.brandColor());
        brandModel.put("logo_url", absolute(brand.logoUrl()));
        brandModel.put("support_url", brand.supportUrl());
        brandModel.put("powered_by", brand.showPoweredBy());

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("subject", subject == null ? "" : subject);
        model.put("content", body);
        model.put("preheader", preheader(body));
        model.put("link", absolute(actionUrl));
        model.put("action_label", "Open in " + name);
        model.put("brand", brandModel);
        model.put("footer", footer);
        model.put("recipient", email == null ? Map.of() : Map.of("email", email));
        model.put("year", Year.now().getValue());
        model.put("site_url", siteUrl());
        return model;
    }

    /** Links and images in mail need the full address: {@code baobab.notifications.site-url} plus the path. */
    private String absolute(String url) {
        if (url == null || url.isBlank()) return null;
        if (url.matches("(?i)https?://.*")) return url;
        String site = siteUrl();
        return site == null || !url.startsWith("/") ? null : site + url;
    }

    private String siteUrl() {
        String site = trimmed(properties.getSiteUrl());
        return site == null ? null : site.replaceAll("/+$", "");
    }

    private static String preheader(String body) {
        String text = SimpleTemplate.plainText(body);
        if (text == null) return null;
        text = text.replaceAll("\\s+", " ").trim();
        return text.length() > 140 ? text.substring(0, 139) + "…" : text;
    }

    private static String read(String path) {
        try {
            return new String(new ClassPathResource(path).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new BaobabConfigurationException("The built-in email layout " + path + " is missing.", missing);
        }
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
