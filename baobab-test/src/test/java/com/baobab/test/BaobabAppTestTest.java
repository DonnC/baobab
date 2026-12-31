package com.baobab.test;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The kit starts a real server on its own database and calls it as a chosen user. */
@BaobabAppTest
class BaobabAppTestTest {
    @Autowired private BaobabTestClient client;

    @Test
    void callsTheApiAsAChosenUser() throws Exception {
        client.asAdmin().post("/api/document/Role", "{\"role_name\": \"Kit Tester\"}").andExpect(status().isCreated());
        client.asAdmin().get("/api/document/Role/Kit Tester").andExpect(status().isOk())
                .andExpect(jsonPath("$.role_name").value("Kit Tester"));
        client.as("nobody@example.org").get("/api/document/Role").andExpect(status().is4xxClientError());
    }
}
