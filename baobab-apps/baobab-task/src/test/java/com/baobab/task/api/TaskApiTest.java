package com.baobab.task.api;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Task's documents through the real API: a sample of testing an app with baobab-test. */
@BaobabAppTest
class TaskApiTest {
    @Autowired private BaobabTestClient client;

    @Test
    void aTaskIsSavedWithItsDefaultsAndReadBack() throws Exception {
        String created = client.asAdmin().post("/api/document/Task", "{\"subject\": \"Check the kit\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String name = JsonPath.read(created, "$.name");
        client.asAdmin().get("/api/document/Task/" + name).andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("Check the kit"));
    }
}
