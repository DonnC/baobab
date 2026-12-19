package com.baobab.server.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class NotificationRendererTest {
    private final NotificationRenderer renderer = new NotificationRenderer();
    private final Map<String, Object> context = Map.of("doc", Map.of("name", "INV-1", "priority", "High"));

    @Test
    void freemarkerAcceptsAngleAndSquareBracketTags() {
        assertThat(renderer.render("freemarker", "<#if doc.priority == \"High\">Urgent ${doc.name}</#if>", context, true))
                .isEqualTo("Urgent INV-1");
        // Desk's Text Editor stores <#if> as text, so a body written there uses square brackets.
        assertThat(renderer.render("freemarker", "<p>[#if doc.priority == \"High\"]Urgent ${doc.name}[/#if]</p>", context, true))
                .isEqualTo("<p>Urgent INV-1</p>");
    }

    @Test
    void spacesSavedAsNbspByTheTextEditorStillFillPlaceholders() {
        assertThat(renderer.render("simple", "<p>Invoice&nbsp;{{&nbsp;doc.name&nbsp;}}&nbsp;is&nbsp;&nbsp;due</p>", context, true))
                .isEqualTo("<p>Invoice INV-1 is&nbsp;&nbsp;due</p>");
        assertThat(renderer.render("simple", "Invoice&nbsp;{{ doc.name }}", context, false)).isEqualTo("Invoice&nbsp;INV-1");
    }
}
