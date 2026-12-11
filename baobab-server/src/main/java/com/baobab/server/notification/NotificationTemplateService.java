package com.baobab.server.notification;

import com.baobab.core.document.NotificationTemplate;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/** Notification Templates: wording for an event, for every channel or one channel type. */
@Service
public class NotificationTemplateService extends DocumentService<NotificationTemplate> {
    private final NotificationRenderer renderer;

    public NotificationTemplateService(BaobabDB db, BResourceRegistry registry, NotificationRenderer renderer) {
        super(db, registry, NotificationTemplate.class);
        this.renderer = renderer;
    }

    @Override
    protected void validate(NotificationTemplate template) {
        template.setTemplateName(trimmed(template.getTemplateName()));
        template.setEvent(trimmed(template.getEvent()));
        template.setChannelType(trimmed(NotificationChannels.normalize(template.getChannelType())));
        if (template.getTemplateName() == null) throw new BaobabValidationException("Name is required.");
        String engine = trimmed(template.getEngine());
        if (engine == null) engine = NotificationRenderer.SIMPLE;
        if (!NotificationRenderer.SIMPLE.equals(engine) && !NotificationRenderer.FREEMARKER.equals(engine))
            throw new BaobabValidationException("Engine must be simple or freemarker.");
        template.setEngine(engine);
        if (template.getEnabled() == null) template.setEnabled(true);
        if (template.getSubject() == null && template.getBody() == null && template.getTextBody() == null)
            throw new BaobabValidationException("A template needs a subject, a body or a text.");
        try {
            renderer.check(engine, template.getSubject(), false);
            renderer.check(engine, template.getBody(), true);
            renderer.check(engine, template.getTextBody(), false);
        } catch (BaobabNotificationException invalid) {
            throw new BaobabValidationException(invalid.getMessage());
        }
    }

    /** The enabled template for an event and channel type, or for the event on every channel. */
    public Optional<NotificationTemplate> forEvent(String event, String channelType) {
        if (event == null) return Optional.empty();
        List<NotificationTemplate> found = getList(BaobabConstants.Resources.NOTIFICATION_TEMPLATE, List.of(
                new FilterCriterion("event", SqlFilterOperator.EQ, event),
                new FilterCriterion("enabled", SqlFilterOperator.EQ, true)), 50, 0);
        String wanted = NotificationChannels.normalize(channelType);
        return found.stream().filter(template -> !wanted.isEmpty() && wanted.equals(NotificationChannels.normalize(template.getChannelType()))).findFirst()
                .or(() -> found.stream().filter(template -> template.getChannelType() == null || template.getChannelType().isBlank()).findFirst());
    }

    public Optional<NotificationTemplate> named(String name) {
        return getDocument(BaobabConstants.Resources.NOTIFICATION_TEMPLATE, name)
                .filter(template -> !Boolean.FALSE.equals(template.getEnabled()));
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
