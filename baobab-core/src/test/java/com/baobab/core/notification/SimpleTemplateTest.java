package com.baobab.core.notification;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SimpleTemplateTest {

    private final Map<String, Object> context = Map.of(
            "doc", Map.of("subject", "Fix <the> roof", "amount", 12),
            "recipient", Map.of("full_name", "Ann O'Neil"));

    @Test
    void fillsDottedPathsAndLeavesMissingValuesEmpty() {
        assertThat(SimpleTemplate.render("{{doc.subject}} for {{ recipient.full_name }}{{ doc.missing }}{{ nope.deep }}", context, false))
                .isEqualTo("Fix <the> roof for Ann O'Neil");
        assertThat(SimpleTemplate.render("Total {{ doc.amount }}", context, false)).isEqualTo("Total 12");
    }

    @Test
    void escapesValuesInHtmlButNotTheTemplate() {
        assertThat(SimpleTemplate.render("<b>{{ doc.subject }}</b> {{ recipient.full_name }}", context, true))
                .isEqualTo("<b>Fix &lt;the&gt; roof</b> Ann O&#39;Neil");
    }

    @Test
    void leavesTextWithoutPlaceholdersAlone() {
        assertThat(SimpleTemplate.render("Price is $5 {not a field}", context, true)).isEqualTo("Price is $5 {not a field}");
        assertThat(SimpleTemplate.render(null, context, true)).isNull();
    }

    @Test
    void turnsSimpleHtmlIntoPlainText() {
        assertThat(SimpleTemplate.plainText("<p>Hello &amp; welcome</p><p>Line<br>two</p>")).isEqualTo("Hello & welcome\nLine\ntwo");
    }
}
