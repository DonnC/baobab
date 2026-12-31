package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Lists filter, sort and count on the server, across every page, within what the user may see. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(BaobabListFiltersIntegrationTest.ClerkLimits.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabListFiltersIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private com.baobab.core.service.GenericDocumentService genericDocuments;

    private String suffix;
    private String northOneId;
    private String southOneId;

    /** Users who cannot delete tasks see only northern ones, and never their priority. */
    @TestConfiguration
    static class ClerkLimits {
        @Bean
        BaobabRecordScope northOnly() {
            return documentType -> "Task".equals(documentType) && !Baobab.can("Task", "DELETE")
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "North%"))
                    : List.of();
        }

        @Bean
        BaobabFieldPolicy hidePriority() {
            return new BaobabFieldPolicy() {
                @Override
                public void beforeResponse(String documentType, Map<String, Object> document) {
                    if ("Task".equals(documentType) && !Baobab.can("Task", "DELETE")) {
                        document.remove("priority");
                    }
                }
            };
        }
    }

    @BeforeEach
    void createTasks() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        northOneId = createTask("North one " + suffix, "2026-01-10", "Low");
        createTask("North two " + suffix, "2026-03-10", "High");
        southOneId = createTask("South one " + suffix, "2026-02-10", "High");
        createTask("North none " + suffix, null, "Medium");
    }

    @Test
    void filtersSortsAndCountsAcrossEveryPage() throws Exception {
        String mine = "[\"subject\",\"like\",\"%" + suffix.toUpperCase() + "\"]";

        list("?limit=1&filters=" + filters(mine), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(header().string(BaobabDocumentController.TOTAL_COUNT_HEADER, "4"));

        list("?filters=" + filters(mine, "[\"due_date\",\">=\",\"2026-02-01\"]") + "&order_by=due_date&order=desc", ADMIN)
                .andExpect(jsonPath("$[*].subject", contains("North two " + suffix, "South one " + suffix)))
                .andExpect(header().string(BaobabDocumentController.TOTAL_COUNT_HEADER, "2"));

        list("?filters=" + filters(mine, "[\"priority\",\"in\",[\"Low\",\"Medium\"]]") + "&order_by=subject", ADMIN)
                .andExpect(jsonPath("$[*].subject", contains("North none " + suffix, "North one " + suffix)));

        list("?filters=" + filters(mine, "[\"due_date\",\"is\",\"not set\"]"), ADMIN)
                .andExpect(jsonPath("$[*].subject", contains("North none " + suffix)));

        list("?priority=High&filters=" + filters(mine, "[\"due_date\",\"is\",\"set\"]", "[\"priority\",\"!=\",\"Low\"]"), ADMIN)
                .andExpect(header().string(BaobabDocumentController.TOTAL_COUNT_HEADER, "2"));
    }

    @Test
    void cursorPagesMatchOffsetPagesInEveryOrderAndHaveNoEnd() throws Exception {
        String mine = "?filters=" + filters("[\"subject\",\"like\",\"%" + suffix + "\"]");
        for (String order : List.of("", "&order_by=due_date", "&order_by=due_date&order=desc", "&order_by=subject&order=desc")) {
            for (String fields : List.of("", "&fields=subject")) {
                List<String> byOffset = new java.util.ArrayList<>();
                for (int offset = 0; offset < 4; offset++)
                    byOffset.add(com.jayway.jsonpath.JsonPath.read(list(mine + order + fields + "&limit=1&offset=" + offset, ADMIN)
                            .andReturn().getResponse().getContentAsString(), "$[0].subject"));
                // One row a page, so every page but the last carries a cursor, and the due dates include an empty one.
                List<String> byCursor = new java.util.ArrayList<>();
                String after = null;
                for (int page = 0; page < 6; page++) {
                    var response = list(mine + order + fields + "&limit=1&count=false" + (after == null ? "" : "&after=" + after), ADMIN)
                            .andExpect(status().isOk()).andReturn().getResponse();
                    List<String> subjects = com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$[*].subject");
                    byCursor.addAll(subjects);
                    after = response.getHeader(BaobabDocumentController.NEXT_CURSOR_HEADER);
                    if (after == null || subjects.isEmpty()) break;
                }
                org.assertj.core.api.Assertions.assertThat(byCursor).as(order + fields).containsExactlyElementsOf(byOffset);
            }
        }
        // Repeated and empty values at every page size: no row is skipped or read twice when pages cross from one value
        // to the next or from the values into the empty ones.
        for (String[] extra : List.of(new String[]{"Dup a", "2026-01-10"}, new String[]{"Dup b", "2026-01-10"}, new String[]{"Dup c", "2026-02-10"},
                new String[]{"Empty a", null}, new String[]{"Empty b", null}))
            createTask(extra[0] + " " + suffix, extra[1], "Low");
        for (String order : List.of("&order_by=due_date", "&order_by=due_date&order=desc", "&order_by=subject"))
            for (int size : List.of(1, 2, 3)) {
                List<String> all = com.jayway.jsonpath.JsonPath.read(list(mine + order + "&limit=50", ADMIN).andReturn().getResponse().getContentAsString(), "$[*].subject");
                org.assertj.core.api.Assertions.assertThat(all).hasSize(9);
                List<String> byCursor = new java.util.ArrayList<>();
                String after = null;
                for (int page = 0; page < 20; page++) {
                    var response = list(mine + order + "&fields=subject&count=false&limit=" + size + (after == null ? "" : "&after=" + after), ADMIN)
                            .andExpect(status().isOk()).andReturn().getResponse();
                    byCursor.addAll(com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$[*].subject"));
                    after = response.getHeader(BaobabDocumentController.NEXT_CURSOR_HEADER);
                    if (after == null) break;
                }
                org.assertj.core.api.Assertions.assertThat(byCursor).as(order + " by " + size).containsExactlyElementsOf(all);
            }
        // The Java reader pages the same way.
        com.baobab.core.persistence.ListOrder byDue = com.baobab.core.persistence.ListOrder.ascending("due_date");
        List<String> javaPages = new java.util.ArrayList<>();
        List<FilterCriterion> javaFilter = List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "%" + suffix));
        com.baobab.core.security.TenantContext.runAs(new com.baobab.core.security.TenantExecution(TENANT, ADMIN,
                java.util.Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
            String next = null;
            do {
                var page = genericDocuments.getPage("Task", javaFilter, byDue, next, 2);
                page.records().forEach(task -> javaPages.add(String.valueOf(task.fieldValue("subject"))));
                next = page.next();
            } while (next != null);
        });
        List<String> ascending = com.jayway.jsonpath.JsonPath.read(list(mine + "&order_by=due_date&limit=50", ADMIN).andReturn().getResponse().getContentAsString(), "$[*].subject");
        org.assertj.core.api.Assertions.assertThat(javaPages).containsExactlyElementsOf(ascending);

        // A cursor belongs to its order.
        String first = list(mine + "&limit=1", ADMIN).andReturn().getResponse().getHeader(BaobabDocumentController.NEXT_CURSOR_HEADER);
        list(mine + "&limit=1&order_by=subject&after=" + first, ADMIN).andExpect(status().isBadRequest());
        list(mine + "&limit=1&after=not-a-cursor", ADMIN).andExpect(status().isBadRequest());
    }

    @Test
    void oneSearchLooksInSeveralFieldsAndCanLeaveOutTheTotal() throws Exception {
        list("?order_by=subject&search=" + suffix.toUpperCase() + "&search_in=name,subject", ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(4)))
                .andExpect(header().string(BaobabDocumentController.TOTAL_COUNT_HEADER, "4"));
        list("?count=false&priority=High&order_by=subject&search=" + suffix, ADMIN)
                .andExpect(jsonPath("$[*].subject", contains("North two " + suffix, "South one " + suffix)))
                .andExpect(header().doesNotExist(BaobabDocumentController.TOTAL_COUNT_HEADER));
        // Wildcards in the text are ordinary characters.
        list("?search=North%25" + suffix, ADMIN).andExpect(jsonPath("$", hasSize(0)));
        list("?search=x&search_in=due_date", ADMIN).andExpect(status().isBadRequest());

        String clerk = clerkWithTaskRights();
        list("?search=" + suffix, clerk).andExpect(jsonPath("$", hasSize(3)));
        list("?search=High&search_in=priority", clerk).andExpect(status().isBadRequest());
    }

    @Test
    void aSaveWithoutARequiredValueIsRefused() throws Exception {
        as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"priority\": \"Low\"}"), ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("Subject is required.")));
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/Task/" + northOneId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \" \"}"), ADMIN).andExpect(status().isBadRequest());
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/Task/" + northOneId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"priority\": \"High\"}"), ADMIN).andExpect(status().isOk());
    }

    /** A screen that holds links looks their records up together, by id. */
    @Test
    void findsRecordsByTheirIds() throws Exception {
        String found = list("?filters=" + filters("[\"subject\",\"=\",\"North one " + suffix + "\"]"), ADMIN)
                .andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(found, "$[0].id");
        list("?filters=" + filters("[\"id\",\"in\",[\"" + id + "\",\"" + java.util.UUID.randomUUID() + "\"]]"), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].subject", contains("North one " + suffix)));
        list("?filters=" + filters("[\"id\",\"=\",\"not-an-id\"]"), ADMIN).andExpect(status().isBadRequest());
    }

    @Test
    void refusesFiltersThatDoNotFitTheDocument() throws Exception {
        list("?filters=" + filters("[\"due_date\",\">\",\"next week\"]"), ADMIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("not a valid value for")));
        list("?filters=" + filters("[\"salary\",\"=\",\"1\"]"), ADMIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("has no field salary")));
        list("?filters=" + filters("[\"subject\",\"~\",\"x\"]"), ADMIN).andExpect(status().isBadRequest());
        list("?filters=" + filters("[\"due_date\",\"like\",\"2026%\"]"), ADMIN).andExpect(status().isBadRequest());
        list("?filters=not-json", ADMIN).andExpect(status().isBadRequest());
        list("?order_by=sub_task_items", ADMIN).andExpect(status().isBadRequest());
        list("?order_by=subject&order=sideways", ADMIN).andExpect(status().isBadRequest());
        list("?salary=1", ADMIN).andExpect(status().isBadRequest());
    }

    @Test
    void theTotalAndTheFiltersStayWithinWhatTheUserMaySee() throws Exception {
        String clerk = clerkWithTaskRights();
        String mine = "[\"subject\",\"like\",\"%" + suffix + "\"]";

        list("?filters=" + filters(mine), clerk)
                .andExpect(status().isOk())
                .andExpect(header().string(BaobabDocumentController.TOTAL_COUNT_HEADER, "3"));
        // Filtering or sorting by a hidden field would reveal its values a guess at a time.
        list("?filters=" + filters(mine, "[\"priority\",\"=\",\"High\"]"), clerk).andExpect(status().isBadRequest());
        list("?order_by=priority", clerk).andExpect(status().isBadRequest());
        list("?priority=High", clerk).andExpect(status().isBadRequest());
    }

    @Test
    void aRecordReadByItsIdStaysWithinTheUsersScope() throws Exception {
        String clerk = clerkWithTaskRights();
        // Links store ids, so a form showing a link's title reads the record by id.
        as(get("/api/document/Task/" + northOneId), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("North one " + suffix));
        as(get("/api/document/Task/" + southOneId), clerk).andExpect(status().isNotFound());
    }

    private static String filters(String... triples) {
        return java.net.URLEncoder.encode("[" + String.join(",", triples) + "]", java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private ResultActions list(String query, String actor) throws Exception {
        return as(get(java.net.URI.create("/api/document/Task" + query)), actor);
    }

    private String createTask(String subject, String dueDate, String priority) throws Exception {
        String due = dueDate == null ? "" : ", \"due_date\": \"" + dueDate + "\"";
        return JsonPath.read(as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"" + subject + "\", \"priority\": \"" + priority + "\"" + due + "}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String clerkWithTaskRights() throws Exception {
        String roleId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"List Clerk " + suffix + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content("{\"role\": \"" + roleId
                + "\", \"document_type\": \"Task\", \"has_read\": true}"), ADMIN)
                .andExpect(status().isCreated());
        String clerk = "list-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + clerk + "\", \"first_name\": \"List\", \"primary_role\": \"" + roleId + "\"}"), ADMIN)
                .andExpect(status().isCreated());
        return clerk;
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}
