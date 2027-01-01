package com.baobab.organization.report;

import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The reports and printouts the Organization app ships, run through the real API on a small tree. */
@BaobabAppTest
class OrganizationReportsTest {
    @Autowired private BaobabTestClient client;

    private String tag;
    private final LocalDate today = LocalDate.now();

    private String post(String type, String json) throws Exception {
        return client.asAdmin().post("/api/document/" + type, json).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private String duty(String name) throws Exception {
        String found = client.asAdmin().get("/api/document/Responsibility/" + name).andReturn().getResponse().getContentAsString();
        if (found.contains("\"id\"")) return JsonPath.read(found, "$.id");
        return JsonPath.read(post("Responsibility", "{\"responsibility_name\":\"" + name + "\",\"one_holder\":true,\"is_active\":true}"), "$.id");
    }

    private final Map<String, String> unitNames = new HashMap<>();

    private String unit(String name, String parent, boolean group) throws Exception {
        String created = post("OrganizationUnit", "{\"unit_name\":\"" + name + " " + tag + "\",\"code\":\"" + name.charAt(0) + tag
                + "\",\"is_group\":" + group + ",\"is_active\":true" + (parent == null ? "" : ",\"parent_unit\":\"" + parent + "\"") + "}");
        String id = JsonPath.read(created, "$.id");
        unitNames.put(id, JsonPath.read(created, "$.name"));
        return id;
    }

    private String person(String name) throws Exception {
        return JsonPath.read(post("User", "{\"email\":\"" + name + "-" + tag + "@example.org\",\"first_name\":\"" + name + "\",\"login_enabled\":false}"), "$.id");
    }

    private String assign(String person, String unit, String duty, boolean acting, LocalDate to) throws Exception {
        return JsonPath.read(post("Assignment", "{\"person\":\"" + person + "\",\"unit\":\"" + unit + "\",\"is_primary\":true,\"is_acting\":" + acting
                + (duty == null ? "" : ",\"responsibility\":\"" + duty + "\"") + ",\"from_date\":\"" + today.minusDays(30) + "\""
                + (to == null ? "" : ",\"to_date\":\"" + to + "\"") + "}"), "$.name");
    }

    private String report(String key) throws Exception {
        String all = client.asAdmin().get("/api/document/Report?limit=200").andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(all, "$[?(@.report_key == 'organization." + key + "')].name");
        assertThat(names).as("shipped report " + key).hasSize(1);
        return names.get(0);
    }

    private List<Map<String, Object>> rows(String key, String filters) throws Exception {
        String body = client.asAdmin().post("/api/reports/" + report(key) + "/rows", "{\"filters\":" + filters + ",\"offset\":0,\"limit\":50}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.rows");
    }

    @Test
    void shippedReportsAnswerFromTheTreeAndPrintoutsPrint() throws Exception {
        tag = UUID.randomUUID().toString().substring(0, 6);
        String manager = duty("Manager");
        String region = unit("Region", null, true);
        String branch = unit("Branch", region, true);
        String counter = unit("Counter", branch, false);
        String boss = person("boss");
        String teller = person("teller");
        String relief = person("relief");
        assign(boss, branch, manager, false, null);
        assign(teller, counter, null, false, null);
        String acting = assign(relief, counter, null, true, today.plusDays(10));
        String scope = "{\"unit\":\"" + region + "\"}";

        List<Map<String, Object>> perUnit = rows("people-per-unit", scope);
        assertThat(perUnit).extracting(row -> row.get("unit"), row -> ((Number) row.get("people")).intValue())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Counter " + tag, 2), org.assertj.core.groups.Tuple.tuple("Branch " + tag, 1));

        assertThat(rows("units-without-a-head", scope)).extracting(row -> row.get("unit"))
                .containsExactlyInAnyOrder("Region " + tag, "Counter " + tag);

        assertThat(rows("acting-and-temporary", scope)).extracting(row -> row.get("person"))
                .containsExactly("relief-" + tag + "@example.org");

        List<Map<String, Object>> lines = rows("who-reports-to-whom", scope);
        Map<String, Object> tellerLine = lines.stream().filter(row -> ("teller-" + tag + "@example.org").equals(row.get("person"))).findFirst().orElseThrow();
        assertThat(tellerLine.get("reports_to")).isEqualTo("boss-" + tag + "@example.org");
        assertThat(String.valueOf(tellerLine.get("found_by"))).contains("Manager of Branch " + tag);

        // An assignment that ended is not counted, and a unit outside the chosen one is not either.
        String former = person("former");
        assign(former, counter, null, false, today.minusDays(1));
        String other = unit("Other", null, false);
        assign(person("elsewhere"), other, null, false, null);
        assertThat(rows("people-per-unit", scope)).extracting(row -> ((Number) row.get("people")).intValue()).containsExactly(2, 1);
        assertThat(rows("acting-and-temporary", scope)).extracting(row -> row.get("person"))
                .containsExactly("relief-" + tag + "@example.org");

        String letter = client.asAdmin().get("/api/print/Assignment/" + acting + "?layout=Assignment letter")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(letter).contains("Acting assignment").contains("Counter " + tag).contains("until <strong>");
        String unitName = unitNames.get(counter);
        String profile = client.asAdmin().get("/api/print/OrganizationUnit/" + unitName + "?layout=Unit profile")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(profile).contains("Counter " + tag).contains("Prepared by");
    }
}
