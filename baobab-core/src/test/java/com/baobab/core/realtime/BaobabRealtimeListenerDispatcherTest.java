package com.baobab.core.realtime;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabRealtimeListenerDispatcherTest {

    @Test
    void shouldDispatchRealtimeEventsToSupportedListenersInOrder() {
        List<String> seen = new ArrayList<>();
        BaobabRealtimeListenerDispatcher dispatcher = new BaobabRealtimeListenerDispatcher(List.of(
                new RecordingListener(50, "second", seen),
                new RecordingListener(10, "first", seen),
                new FilteringListener(seen)));

        dispatcher.handle(new BaobabRealtimePublishedEvent(
                RealtimeDispatchRequest.builder().category("task.completed").build(),
                RealtimeMessage.builder().category("task.completed").title("done").build(),
                RealtimeAudience.TENANT,
                "/topic/documents",
                "tenant-a"));

        assertThat(seen).containsExactly("first", "second");
    }

    private record RecordingListener(int order, String name, List<String> seen) implements BaobabRealtimeListener {
        @Override
        public boolean supports(BaobabRealtimePublishedEvent event) {
            return true;
        }

        @Override
        public void onPublished(BaobabRealtimePublishedEvent event) {
            seen.add(name);
        }
    }

    private record FilteringListener(List<String> seen) implements BaobabRealtimeListener {
        @Override
        public boolean supports(BaobabRealtimePublishedEvent event) {
            return false;
        }

        @Override
        public void onPublished(BaobabRealtimePublishedEvent event) {
            seen.add("filtered");
        }
    }
}
