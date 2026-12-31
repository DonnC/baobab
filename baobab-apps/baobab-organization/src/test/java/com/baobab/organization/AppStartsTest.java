package com.baobab.organization;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Starts a real Baobab server with this app on an in-memory database. Add your own tests next to it. */
@BaobabAppTest
class AppStartsTest {
    @Autowired private BaobabTestClient client;

    @Test
    void theServerStartsWithThisApp() throws Exception {
        client.asAdmin().get("/api/document/User?limit=1").andExpect(status().isOk());
    }
}
