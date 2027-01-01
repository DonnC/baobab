package com.baobab.task.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The portal's overview counts through the real query API, so the numbers follow what the person may read. */
@BaobabAppTest
class TaskPortalOverviewTest {
    @Autowired private BaobabTestClient client;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    @Test
    void countsEachStatusAndLeavesFinishedWorkOutOfOverdue() throws Exception {
        Map<String, Object> before = overview();
        task("Open", LocalDate.now().minusDays(2));
        task("Done", LocalDate.now().minusDays(3));
        task("Blocked", LocalDate.now().plusDays(1));
        Map<String, Object> after = overview();

        assertThat(grew(before, after, "total")).isEqualTo(3);
        assertThat(grew(before, after, "active")).isEqualTo(2);
        assertThat(grew(before, after, "done")).isEqualTo(1);
        assertThat(grew(before, after, "blocked")).isEqualTo(1);
        assertThat(grew(before, after, "overdue")).as("only the open task is late").isEqualTo(1);
    }

    private void task(String status, LocalDate due) throws Exception {
        client.asAdmin().post("/api/document/Task", "{\"subject\": \"" + status + " " + suffix + "\", \"status\": \""
                + status + "\", \"due_date\": \"" + due + "\"}").andExpect(status().isCreated());
    }

    private Map<String, Object> overview() throws Exception {
        return JsonPath.read(client.asAdmin().get("/api/task/portal/overview").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$");
    }

    private static long grew(Map<String, Object> before, Map<String, Object> after, String key) {
        return ((Number) after.get(key)).longValue() - ((Number) before.get(key)).longValue();
    }
}
