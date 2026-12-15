package com.baobab.core.mention;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MentionTest {
    private final String id = UUID.randomUUID().toString();

    @Test
    void aMentionIsReadBackFromTheTextItWasWrittenIn() {
        Mention ana = Mention.user(id, "Ana Moyo"), task = new Mention("Task", UUID.randomUUID().toString(), "TSK-1");
        String text = "Hi " + ana + ", see " + task + ". Thanks " + ana;
        assertThat(Mention.in(text)).containsExactly(ana, task);
        assertThat(Mention.plain(text)).isEqualTo("Hi @Ana Moyo, see @TSK-1. Thanks @Ana Moyo");
    }

    @Test
    void labelsCannotBreakOutOfAMention() {
        Mention odd = Mention.user(id, "A|B] @[User:x|\n" + "y".repeat(300));
        assertThat(Mention.in("" + odd)).containsExactly(odd);
        assertThat(odd.label()).doesNotContain("|", "]", "[", "\n").hasSizeLessThanOrEqualTo(140);
        assertThat(Mention.user(id, " ").label()).isEqualTo("User");
    }

    @Test
    void ordinaryTextIsLeftAlone() {
        String text = "mail ana@example.org, @ana, @[User:not-an-id|Ana] costs $1 \\ 2";
        assertThat(Mention.in(text)).isEmpty();
        assertThat(Mention.plain(text)).isEqualTo(text);
        assertThat(Mention.in(null)).isEmpty();
        assertThat(Mention.plain(null)).isNull();
    }
}
