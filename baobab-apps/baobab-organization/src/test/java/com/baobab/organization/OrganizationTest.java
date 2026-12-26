package com.baobab.organization;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Organization app through the real API: units in a tree, assignments, superiors, the rules and transfer. */
@BaobabAppTest
class OrganizationTest {
    @Autowired private BaobabTestClient client;

    private String post(String type, String json) throws Exception {
        return client.asAdmin().post("/api/document/" + type, json).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private String id(String type, String json) throws Exception {
        return JsonPath.read(post(type, json), "$.id");
    }

    private String duty(String name, boolean oneHolder) throws Exception {
        String found = client.asAdmin().get("/api/document/Responsibility/" + name).andReturn().getResponse().getContentAsString();
        if (found.contains("\"id\"")) return JsonPath.read(found, "$.id");
        return id("Responsibility", "{\"responsibility_name\":\"" + name + "\",\"one_holder\":" + oneHolder + ",\"is_active\":true}");
    }

    private String unit(String name, String code, String parent, boolean group) throws Exception {
        return id("OrganizationUnit", "{\"unit_name\":\"" + name + "\",\"code\":\"" + code + "\",\"is_group\":" + group
                + ",\"is_active\":true" + (parent == null ? "" : ",\"parent_unit\":\"" + parent + "\"") + "}");
    }

    private String person(String email) throws Exception {
        return id("User", "{\"email\":\"" + email + "\",\"first_name\":\"" + email.substring(0, email.indexOf('@')) + "\",\"login_enabled\":false}");
    }

    private String assign(String person, String unit, String duty, boolean primary, boolean acting, String from, String to) throws Exception {
        String created = post("Assignment", "{\"person\":\"" + person + "\",\"unit\":\"" + unit + "\",\"is_primary\":" + primary
                + ",\"is_acting\":" + acting + (duty == null ? "" : ",\"responsibility\":\"" + duty + "\"")
                + ",\"from_date\":\"" + from + "\"" + (to == null ? "" : ",\"to_date\":\"" + to + "\"") + "}");
        return JsonPath.read(created, "$.name");
    }

    @Test
    void superiorsPeopleRulesAndTransfer() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String manager = duty("Manager", true);
        String bank = unit("Bank " + tag, "B" + tag, null, true);
        String region = unit("Region " + tag, "R" + tag, bank, true);
        String branch = unit("Branch " + tag, "BR" + tag, region, true);
        String counter = unit("Counter " + tag, "C" + tag, branch, false);
        String other = unit("Other " + tag, "O" + tag, region, false);

        String regional = person("regional-" + tag + "@example.org");
        String branchBoss = person("boss-" + tag + "@example.org");
        String acting = person("acting-" + tag + "@example.org");
        String teller = person("teller-" + tag + "@example.org");
        LocalDate today = LocalDate.now();

        assign(regional, region, manager, true, false, today.minusDays(100).toString(), null);
        assign(branchBoss, branch, manager, true, false, today.minusDays(100).toString(), null);
        String tellerJob = assign(teller, counter, null, true, false, today.minusDays(50).toString(), null);

        // The counter has no manager, so the teller's superior is the branch manager, found one unit up.
        client.asAdmin().get("/api/organization/superior?person=teller-" + tag + "@example.org").andExpect(status().isOk())
                .andExpect(jsonPath("$.superior").value("boss-" + tag + "@example.org"))
                .andExpect(jsonPath("$.how").value("Manager of Branch " + tag + ", a unit above"));
        // The branch manager is not their own superior: the regional manager is.
        client.asAdmin().get("/api/organization/superior?person=boss-" + tag + "@example.org")
                .andExpect(jsonPath("$.superior").value("regional-" + tag + "@example.org"));

        // An acting manager comes first while acting.
        assign(acting, other, null, true, false, today.minusDays(200).toString(), null);
        assign(acting, branch, manager, false, true, today.minusDays(1).toString(), today.plusDays(5).toString());
        client.asAdmin().get("/api/organization/superior?person=teller-" + tag + "@example.org")
                .andExpect(jsonPath("$.superior").value("acting-" + tag + "@example.org"))
                .andExpect(jsonPath("$.how").value("Acting manager of Branch " + tag + ", a unit above"));

        // Rules: one regular manager per unit, one primary per person, dates in order.
        client.asAdmin().post("/api/document/Assignment", "{\"person\":\"" + regional + "\",\"unit\":\"" + branch
                        + "\",\"responsibility\":\"" + manager + "\",\"is_primary\":false,\"from_date\":\"" + today + "\"}")
                .andExpect(status().is4xxClientError());
        client.asAdmin().post("/api/document/Assignment", "{\"person\":\"" + teller + "\",\"unit\":\"" + other
                        + "\",\"is_primary\":true,\"from_date\":\"" + today + "\"}")
                .andExpect(status().is4xxClientError());
        client.asAdmin().post("/api/document/Assignment", "{\"person\":\"" + teller + "\",\"unit\":\"" + other
                        + "\",\"is_primary\":false,\"from_date\":\"" + today + "\",\"to_date\":\"" + today.minusDays(1) + "\"}")
                .andExpect(status().is4xxClientError());

        // People of the branch and below: the branch's managers and the teller at the counter.
        String people = client.asAdmin().get("/api/organization/people?below=true&unit=" + branch).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> emails = JsonPath.read(people, "$[*].email");
        assertThat(emails).contains("teller-" + tag + "@example.org", "boss-" + tag + "@example.org", "acting-" + tag + "@example.org")
                .doesNotContain("regional-" + tag + "@example.org");
        client.asAdmin().get("/api/organization/is-in?below=true&person=teller-" + tag + "@example.org&unit=" + region)
                .andExpect(jsonPath("$.in").value(true));

        // The unit tree's People column: current assignments per unit on screen, in one query.
        client.asAdmin().get("/api/core/document/OrganizationUnit/tree/columns?ids=" + counter + "," + branch)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0].label").value("People"))
                .andExpect(jsonPath("$.values.people['" + counter + "']").value(1))
                .andExpect(jsonPath("$.values.people['" + branch + "']").value(2));

        // Transfer: the old assignment ends, a new one starts in the other unit.
        String moved = client.asAdmin().post("/api/organization/transfer",
                        "{\"assignment\":\"" + tellerJob + "\",\"unit\":\"" + other + "\",\"from\":\"" + today.plusDays(1) + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String next = JsonPath.read(moved, "$.assignment");
        client.asAdmin().get("/api/document/Assignment/" + tellerJob).andExpect(jsonPath("$.to_date").value(today.plusDays(1).toString()));
        client.asAdmin().get("/api/document/Assignment/" + next).andExpect(jsonPath("$.unit").value(other));
    }
}
