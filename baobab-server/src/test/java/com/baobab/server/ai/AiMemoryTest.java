package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AiMemoryTest {

    private static void turn(List<AiMemory.Entry> history, int n, String result) {
        history.add(new AiMemory.Entry(true, BaobabAiMessage.user("question " + n)));
        history.add(new AiMemory.Entry(false, new BaobabAiMessage(BaobabAiMessage.Role.ASSISTANT,
                List.of(new BaobabAiMessage.ToolCall("c" + n, "search_records", Map.of("n", n))))));
        history.add(new AiMemory.Entry(false, new BaobabAiMessage(BaobabAiMessage.Role.USER,
                List.of(new BaobabAiMessage.ToolResult("c" + n, result, false)))));
        history.add(new AiMemory.Entry(false, new BaobabAiMessage(BaobabAiMessage.Role.ASSISTANT,
                List.of(new BaobabAiMessage.Text("answer " + n)))));
    }

    private static List<BaobabAiMessage.ToolResult> results(List<BaobabAiMessage> messages) {
        return messages.stream().flatMap(m -> m.parts().stream()).filter(BaobabAiMessage.ToolResult.class::isInstance)
                .map(BaobabAiMessage.ToolResult.class::cast).toList();
    }

    @Test
    void olderResultsAreShortenedAndRecentOnesKept() {
        List<AiMemory.Entry> history = new ArrayList<>();
        String big = "x".repeat(5_000);
        for (int n = 1; n <= 3; n++) turn(history, n, big);

        List<BaobabAiMessage> window = AiMemory.window(history);

        assertThat(window).hasSize(12);
        List<BaobabAiMessage.ToolResult> results = results(window);
        assertThat(results.get(0).content()).hasSizeLessThan(700).endsWith("run the tool again if you need it]");
        assertThat(results.get(1).content()).isEqualTo(big);
        assertThat(results.get(2).content()).isEqualTo(big);
    }

    @Test
    void theBudgetDropsWholeOlderQuestionsButNeverTheLatest() {
        List<AiMemory.Entry> history = new ArrayList<>();
        for (int n = 1; n <= 10; n++) turn(history, n, "y".repeat(40_000));

        List<BaobabAiMessage> window = AiMemory.window(history);

        assertThat(window.stream().mapToInt(AiMemory::size).sum()).isLessThanOrEqualTo(AiMemory.BUDGET);
        assertThat(window.get(0).parts().get(0)).isInstanceOf(BaobabAiMessage.Text.class);
        assertThat(((BaobabAiMessage.Text) window.get(0).parts().get(0)).text()).startsWith("question");
        assertThat(((BaobabAiMessage.Text) window.get(window.size() - 1).parts().get(0)).text()).isEqualTo("answer 10");
        // Every call that is kept still has its result.
        long calls = window.stream().flatMap(m -> m.parts().stream()).filter(BaobabAiMessage.ToolCall.class::isInstance).count();
        assertThat(results(window)).hasSize((int) calls);
    }
}
