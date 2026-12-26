package com.baobab.test;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;


/**
 * Calls Baobab's REST API in a test as a chosen user of a workspace, with that user's roles, record limits and field
 * rules, through the same security and permission checks as a real request:
 * <pre>{@code
 * client.as("clerk@example.org").post("/api/document/Loan", "{\"amount\": 500}").andExpect(status().isCreated());
 * }</pre>
 * Users come from the test database: the built-in administrator and demo users, or ones your test creates.
 */
public final class BaobabTestClient {
    public static final String ADMIN = com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL;
    private final MockMvc mvc;

    BaobabTestClient(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** Requests as {@code user} in the default workspace. */
    public As as(String user) {
        return new As(user, com.baobab.core.utils.BaobabConstants.DEFAULT_TENANT);
    }

    /** Requests as the built-in administrator. */
    public As asAdmin() {
        return as(ADMIN);
    }

    /** One user in one workspace. */
    public final class As {
        private final String user;
        private final String workspace;

        private As(String user, String workspace) {
            this.user = user;
            this.workspace = workspace;
        }

        public As inWorkspace(String workspace) {
            return new As(user, workspace);
        }

        public ResultActions get(String path) throws Exception {
            return send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path));
        }

        public ResultActions post(String path, String json) throws Exception {
            return send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json));
        }

        public ResultActions put(String path, String json) throws Exception {
            return send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path).contentType(MediaType.APPLICATION_JSON).content(json));
        }

        public ResultActions delete(String path) throws Exception {
            return send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path));
        }

        /** Any other request, with this user and workspace added. */
        public ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
            return mvc.perform(request.header(com.baobab.core.utils.BaobabConstants.HEADER_TENANT, workspace)
                    .header(com.baobab.core.utils.BaobabConstants.HEADER_ACTOR, user));
        }
    }
}
