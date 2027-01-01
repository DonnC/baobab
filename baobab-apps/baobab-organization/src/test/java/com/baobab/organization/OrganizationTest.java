package com.baobab.organization;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Organization app through the real API: units in a tree, assignments, superiors, the rules and transfer. */
@BaobabAppTest
class OrganizationTest {
    @Autowired private BaobabTestClient client;
    @Autowired private JdbcTemplate jdbc;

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
    void currentPeopleOfAUnitAreReadThroughOneIndexNotYearsOfHistory() {
        List<String> names = jdbc.queryForList(
                "SELECT LOWER(index_name) FROM information_schema.indexes WHERE LOWER(table_name) = 'tabassignment'", String.class);
        org.assertj.core.api.Assertions.assertThat(names).contains("cidx_assignment_unit_to_date_from_date")
                .contains("fidx_assignment_from_date", "fidx_assignment_to_date");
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
                .andExpect(jsonPath("$.columns[0].list.document_type").value("Assignment"))
                .andExpect(jsonPath("$.columns[0].list.field").value("unit"))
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

    @Test
    void rulesHoldWithoutTheCheckboxesAndScopedPeopleSeeOnlyTheirUnits() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String manager = duty("Manager", true);
        LocalDate today = LocalDate.now();
        String region = unit("Scoped region " + tag, "SR" + tag, null, true);
        String mine = unit("Mine " + tag, "SM" + tag, region, false);
        String theirs = unit("Theirs " + tag, "ST" + tag, region, false);

        // Is Acting not sent: it is stored as unticked, so a second manager is still refused.
        String first = person("first-" + tag + "@example.org");
        String second = person("second-" + tag + "@example.org");
        client.asAdmin().post("/api/document/Assignment", "{\"person\":\"" + first + "\",\"unit\":\"" + mine
                + "\",\"responsibility\":\"" + manager + "\",\"from_date\":\"" + today.minusDays(10) + "\"}").andExpect(status().isCreated());
        client.asAdmin().post("/api/document/Assignment", "{\"person\":\"" + second + "\",\"unit\":\"" + mine
                + "\",\"responsibility\":\"" + manager + "\",\"from_date\":\"" + today + "\"}").andExpect(status().is4xxClientError());

        // Two managers saved before the rules (an empty Acting box on one) can still be told apart and one ended.
        String acting = assign(person("acting2-" + tag + "@example.org"), mine, manager, false, true, today.minusDays(3).toString(), null);
        jdbc.update("UPDATE tabAssignment SET is_acting = NULL WHERE name = ?", acting);
        client.asAdmin().put("/api/document/Assignment/" + acting, "{\"to_date\":\"" + today.plusDays(1) + "\"}").andExpect(status().isOk());

        // An ended assignment is never transferred: its history stays as it was.
        String ended = assign(second, theirs, null, false, false, today.minusDays(400).toString(), today.minusDays(300).toString());
        client.asAdmin().post("/api/organization/transfer", "{\"assignment\":\"" + ended + "\",\"unit\":\"" + mine + "\"}")
                .andExpect(status().is4xxClientError());
        client.asAdmin().post("/api/organization/transfer", "{\"assignment\":\"" + ended + "\",\"unit\":\"" + mine
                        + "\",\"from\":\"" + today.minusDays(350) + "\"}")
                .andExpect(status().is4xxClientError());
        client.asAdmin().get("/api/document/Assignment/" + ended).andExpect(jsonPath("$.to_date").value(today.minusDays(300).toString()));

        // Settings refuse a unit field that doesn't link to a unit.
        client.asAdmin().put("/api/document/OrganizationSettings/OrganizationSettings",
                        "{\"unit_fields\":[{\"document_type\":\"Assignment\",\"unit_field\":\"person\",\"records_by_unit\":1}]}")
                .andExpect(status().is4xxClientError());
        client.asAdmin().put("/api/document/OrganizationSettings/OrganizationSettings",
                        "{\"unit_fields\":[{\"document_type\":\"Assignment\",\"unit_field\":\"unit\",\"records_by_unit\":1,\"include_below\":1}]}")
                .andExpect(status().isOk());
        try {
            String role = JsonPath.read(client.asAdmin().get("/api/document/Role/Organization Manager").andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(), "$.id");
            String officerEmail = "officer-" + tag + "@example.org";
            String officer = id("User", "{\"email\":\"" + officerEmail + "\",\"first_name\":\"Officer\",\"login_enabled\":false,\"primary_role\":\"" + role + "\"}");
            assign(officer, mine, null, true, false, today.minusDays(5).toString(), null);
            assign(person("other-" + tag + "@example.org"), theirs, null, true, false, today.minusDays(5).toString(), null);

            String seen = client.as(officerEmail).get("/api/organization/people?unit=" + region + "&below=true").andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            List<String> emails = JsonPath.read(seen, "$[*].email");
            assertThat(emails).contains(officerEmail, "first-" + tag + "@example.org").doesNotContain("other-" + tag + "@example.org");
            client.as(officerEmail).get("/api/organization/superior?person=other-" + tag + "@example.org").andExpect(status().isNotFound());
            // They can't widen their own reach: an assignment of themselves to another unit is refused before it saves.
            client.as(officerEmail).post("/api/document/Assignment", "{\"person\":\"" + officer + "\",\"unit\":\"" + theirs
                    + "\",\"is_primary\":false,\"from_date\":\"" + today + "\"}").andExpect(status().isForbidden());
            String after = client.as(officerEmail).get("/api/organization/people?unit=" + region + "&below=true")
                    .andReturn().getResponse().getContentAsString();
            assertThat(JsonPath.<List<String>>read(after, "$[*].email")).doesNotContain("other-" + tag + "@example.org");
            // The admin (System Manager) still sees every unit.
            String all = client.asAdmin().get("/api/organization/people?unit=" + region + "&below=true").andReturn().getResponse().getContentAsString();
            assertThat(JsonPath.<List<String>>read(all, "$[*].email")).contains("other-" + tag + "@example.org");
        } finally {
            client.asAdmin().put("/api/document/OrganizationSettings/OrganizationSettings", "{\"unit_fields\":[]}").andExpect(status().isOk());
        }
    }

    @Test
    void committeesApprovalLimitsAndSuperiorsUpTheLine() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String manager = duty("Manager", true);
        String committee = duty("Committee-" + tag, false);
        String approver = id("Responsibility", "{\"responsibility_name\":\"Approver-" + tag + "\",\"is_active\":true,\"approval_limit\":10000}");
        String chief = id("Responsibility", "{\"responsibility_name\":\"Chief-" + tag + "\",\"is_active\":true,\"no_limit\":true}");
        String bank = unit("Bank " + tag, "B" + tag, null, true);
        String region = unit("Region " + tag, "R" + tag, bank, true);
        String branch = unit("Branch " + tag, "BR" + tag, region, true);
        String counter = unit("Counter " + tag, "C" + tag, branch, false);
        LocalDate start = LocalDate.now().minusDays(30);

        String regionBoss = person("rboss-" + tag + "@example.org");
        String branchBoss = person("bboss-" + tag + "@example.org");
        String first = person("member1-" + tag + "@example.org");
        String second = person("member2-" + tag + "@example.org");
        String teller = person("teller-" + tag + "@example.org");
        assign(regionBoss, region, manager, true, false, start.toString(), null);
        assign(branchBoss, branch, manager, true, false, start.toString(), null);
        assign(first, region, committee, true, false, start.toString(), null);
        assign(second, region, committee, true, false, start.toString(), null);
        assign(branchBoss, branch, approver, false, false, start.toString(), null);
        assign(regionBoss, region, chief, false, false, start.toString(), null);
        String tellerJob = assign(teller, counter, null, true, false, start.toString(), null);

        // A committee: nobody at the counter or branch holds it, so the region's members are the answer.
        client.asAdmin().get("/api/organization/nearest-holders?unit=" + counter + "&responsibility=Committee-" + tag)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people.length()").value(2))
                .andExpect(jsonPath("$.how").value("Committee-" + tag + " of Region " + tag + ", a unit above"));

        // Approval limits: 5,000 is within the branch approver's 10,000; 50,000 goes up to the chief with no limit.
        client.asAdmin().get("/api/organization/authority?unit=" + counter + "&amount=5000")
                .andExpect(jsonPath("$.people[0].email").value("bboss-" + tag + "@example.org"))
                .andExpect(jsonPath("$.how").value("Approver-" + tag + " of Branch " + tag + ", a unit above, whose approval limit of 10000 covers 5000"));
        client.asAdmin().get("/api/organization/authority?unit=" + counter + "&amount=50000")
                .andExpect(jsonPath("$.people[0].email").value("rboss-" + tag + "@example.org"))
                .andExpect(jsonPath("$.how").value("Chief-" + tag + " of Region " + tag + ", a unit above, with no approval limit"));
        // A person's own limit on their assignment wins over their responsibility's.
        String job = client.asAdmin().get("/api/document/Assignment/" + tellerJob).andReturn().getResponse().getContentAsString();
        client.asAdmin().put("/api/document/Assignment/" + tellerJob, job.replaceFirst("\\{", "{\"approval_limit\":60000,"))
                .andExpect(status().isOk());
        client.asAdmin().get("/api/organization/authority?unit=" + counter + "&amount=50000")
                .andExpect(jsonPath("$.people[0].email").value("teller-" + tag + "@example.org"));

        // Superiors up the line, nearest first.
        String chain = client.asAdmin().get("/api/organization/superiors?levels=3&person=teller-" + tag + "@example.org")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> superiors = JsonPath.read(chain, "$.superiors[*].email");
        assertThat(superiors).containsExactly("bboss-" + tag + "@example.org", "rboss-" + tag + "@example.org");

        // Workflows can pick these as approvers: one choice per responsibility, and a choice per amount field.
        String options = client.asAdmin().get("/api/workflow/editor/options?document=Assignment").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> rules = JsonPath.read(options, "$.rules.approvers");
        assertThat(rules).contains("organization.unit-holders:Committee-" + tag, "organization.authority:approval_limit",
                "organization.superior-level:2");
        assertThat((String) JsonPath.read(options, "$.rule_help['organization.unit-holders:Committee-" + tag + "'].label"))
                .isEqualTo("Committee-" + tag + " of the request's unit");
        assertThat(committee).isNotBlank();
        assertThat(chief).isNotBlank();

        // Amounts are bounded: no huge or negative numbers.
        client.asAdmin().get("/api/organization/authority?unit=" + counter + "&amount=1e999999999").andExpect(status().isBadRequest());
        client.asAdmin().get("/api/organization/authority?unit=" + counter + "&amount=-5").andExpect(status().isBadRequest());

        // Nobody raises their own approval limit or changes their own responsibility, even an Organization Manager.
        String role = JsonPath.read(client.asAdmin().get("/api/document/Role/Organization Manager").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String keeperEmail = "keeper-" + tag + "@example.org";
        String keeper = id("User", "{\"email\":\"" + keeperEmail + "\",\"first_name\":\"Keeper\",\"login_enabled\":false,\"primary_role\":\"" + role + "\"}");
        String keeperJob = assign(keeper, branch, null, true, false, start.toString(), null);
        client.as(keeperEmail).put("/api/document/Assignment/" + keeperJob, "{\"approval_limit\":999999999999}").andExpect(status().isForbidden());
        client.as(keeperEmail).put("/api/document/Assignment/" + keeperJob, "{\"responsibility\":\"" + chief + "\"}").andExpect(status().isForbidden());
        // They can set someone else's.
        client.as(keeperEmail).put("/api/document/Assignment/" + tellerJob, "{\"approval_limit\":70000}").andExpect(status().isOk());
    }
}
