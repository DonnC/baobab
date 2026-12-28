package com.baobab.server.ai;

import org.springframework.ai.chat.messages.AbstractMessage;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.ToolResultPart;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AiMemoryTest {

    private static void turn(List<AiMemory.Entry> history, int n, String result) {
        history.add(new AiMemory.Entry(true, new UserMessage("question " + n)));
        history.add(new AiMemory.Entry(false, AssistantMessage.builder().content("").toolCalls(
                List.of(new AssistantMessage.ToolCall("c" + n, "function", "search_records", "{\"n\":" + n + "}"))).build()));
        history.add(new AiMemory.Entry(false, ToolResponseMessage.builder().results(
                List.of(AiToolbox.result("c" + n, "search_records", result, false))).build()));
        history.add(new AiMemory.Entry(false, new AssistantMessage("answer " + n)));
    }

    private static List<String> results(List<Message> messages) {
        return messages.stream().flatMap(m -> ((AbstractMessage) m).getParts().stream()).filter(ToolResultPart.class::isInstance)
                .map(part -> ((ToolResultPart) part).toToolResponse().responseData()).toList();
    }

    @Test
    void olderResultsAreShortenedAndRecentOnesKept() {
        List<AiMemory.Entry> history = new ArrayList<>();
        String big = "x".repeat(5_000);
        for (int n = 1; n <= 3; n++) turn(history, n, big);

        List<Message> window = AiMemory.window(history);

        assertThat(window).hasSize(12);
        List<String> results = results(window);
        assertThat(results.get(0)).hasSizeLessThan(700).endsWith("run the tool again if you need it]");
        assertThat(results.get(1)).isEqualTo(big);
        assertThat(results.get(2)).isEqualTo(big);
    }

    @Test
    void theBudgetDropsWholeOlderQuestionsButNeverTheLatest() {
        List<AiMemory.Entry> history = new ArrayList<>();
        for (int n = 1; n <= 10; n++) turn(history, n, "y".repeat(40_000));

        List<Message> window = AiMemory.window(history);

        assertThat(window.stream().mapToInt(AiMemory::size).sum()).isLessThanOrEqualTo(AiMemory.BUDGET);
        assertThat(window.getFirst()).isInstanceOf(UserMessage.class);
        assertThat(window.getLast().getText()).isEqualTo("answer 10");
        // Every call that is kept still has its result.
        long calls = window.stream().filter(AssistantMessage.class::isInstance).mapToLong(m -> ((AssistantMessage) m).getToolCalls().size()).sum();
        assertThat(results(window)).hasSize((int) calls);
    }

    @Test
    void aLatestQuestionLongerThanTheBudgetIsShortenedWithANote() {
        List<AiMemory.Entry> history = new ArrayList<>();
        history.add(new AiMemory.Entry(true, new UserMessage("y".repeat(AiMemory.BUDGET + 80_000))));
        List<Message> window = AiMemory.window(history);
        String sent = window.getLast().getText();
        assertThat(sent.length()).isLessThan(AiMemory.BUDGET + 200);
        assertThat(sent).endsWith("more characters of this message were left out because it is too long to send]");
    }

    @Test
    void eachStepIsKeptToTheRequestBudgetByShorteningTheOldestResultsFirst() {
        List<AiMemory.Entry> history = new ArrayList<>();
        for (int n = 1; n <= 4; n++) turn(history, n, "z".repeat(60_000));
        List<Message> step = history.stream().map(AiMemory.Entry::message).toList();
        List<Message> fitted = AiMemory.fit(step);
        assertThat(fitted.stream().mapToInt(AiMemory::size).sum()).isLessThanOrEqualTo(AiMemory.REQUEST_BUDGET);
        assertThat(results(fitted).getFirst()).endsWith("[earlier result shortened; run the tool again if you need it]");
        assertThat(results(fitted).getLast()).hasSize(60_000);
        // Within the budget nothing changes.
        List<Message> small = step.subList(0, 4);
        assertThat(AiMemory.fit(small)).isSameAs(small);
    }
}
