package com.baobab.server.query;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Queries read link paths, formulas, groups and totals in one statement, and refuse what the caller may not read; saved
 * reports run them, SQL and app code page by page, and export every row as CSV, Excel or PDF in a background job.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.reports.excel-sheet-rows=2")
@org.springframework.context.annotation.Import(QueryIntegrationTest.Squares.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QueryIntegrationTest {

    private static final String ACTOR = "developer@baobab.local";
    private static final String TENANT = "tenant-alpha";

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.baobab.core.job.JobWorker worker;
    @Autowired private com.baobab.core.job.JobManager jobs;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        design();
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabQueryInvoice"));
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabQueryCustomer"));
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabReportSchedule"));
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabReport"));
        customer("Acme", "North");
        customer("Bolt", "South");
        invoice("INV-1", "Acme", "100", "10", "Paid", "USD");
        invoice("INV-2", "Acme", "50.5", "0", "Paid", "USD");
        invoice("INV-3", "Bolt", "200", "20", "Draft", "ZWG");
        invoice("INV-4", "Bolt", "30", "", "Paid", "USD");
    }

    @Test
    void rowsReadLinkPathsAndFormulasPageByPage() throws Exception {
        query("""
                {"columns": [{"expression": "title"}, {"expression": "customer.region"}, {"as": "net", "expression": "total - coalesce(discount, 0)"},
                             {"as": "label", "expression": "concat(customer.customer_name, ' / ', currency)"},
                             {"as": "third", "expression": "round(total / 3, 2)"}],
                 "filters": [["status", "=", "Paid"]], "order_by": [{"column": "net", "descending": true}], "limit": 2, "total": true}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].title").value("INV-1"))
                .andExpect(jsonPath("$.rows[0]['customer.region']").value("North"))
                .andExpect(jsonPath("$.rows[0].net").value(90))
                .andExpect(jsonPath("$.rows[0].label").value("Acme / USD"))
                .andExpect(jsonPath("$.rows[0].third").value(33.33))
                .andExpect(jsonPath("$.rows[1].title").value("INV-2"))
                .andExpect(jsonPath("$.total").value(3));
        query("""
                {"columns": [{"expression": "title"}], "filters": [["status", "=", "Paid"]],
                 "order_by": [{"column": "title"}], "limit": 2, "offset": 2}
                """)
                .andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].title").value("INV-4"));
    }

    @Test
    void groupsAndTotalsAreCountedInTheDatabase() throws Exception {
        query("""
                {"columns": [{"expression": "customer.region"}, {"expression": "currency"},
                             {"as": "invoiced", "expression": "total", "aggregate": "sum"}, {"as": "invoices", "aggregate": "count"},
                             {"as": "paid", "expression": "if(status = 'Paid', total, 0)", "aggregate": "sum"}],
                 "group_by": ["customer.region", "currency"], "order_by": [{"column": "invoiced", "descending": true}],
                 "total": true, "totals": true}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(3))
                .andExpect(jsonPath("$.rows[0]['customer.region']").value("South"))
                .andExpect(jsonPath("$.rows[0].currency").value("ZWG"))
                .andExpect(jsonPath("$.rows[0].invoiced").value(200))
                .andExpect(jsonPath("$.rows[0].paid").value(0))
                .andExpect(jsonPath("$.rows[1].invoiced").value(150.5))
                .andExpect(jsonPath("$.rows[1].invoices").value(2))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.totals.invoiced").value(380.5))
                .andExpect(jsonPath("$.totals.invoices").value(4))
                .andExpect(jsonPath("$.totals.paid").value(180.5));
        query("""
                {"columns": [{"as": "month", "expression": "month(posting_date)"}, {"as": "n", "aggregate": "count"}],
                 "group_by": ["month"]}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].month").value(12))
                .andExpect(jsonPath("$.rows[0].n").value(4));
    }

    @Test
    void whatCannotBeReadOrMeantIsRefusedPlainly() throws Exception {
        query("{\"columns\": [{\"expression\": \"pin\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("secret")));
        query("{\"columns\": [{\"expression\": \"nothing\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("no field \"nothing\"")));
        query("{\"columns\": [{\"expression\": \"status\", \"aggregate\": \"sum\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("needs numbers")));
        query("{\"columns\": [{\"expression\": \"title\"}, {\"as\": \"n\", \"aggregate\": \"count\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("must be grouped or totalled")));
        query("{\"columns\": [{\"expression\": \"title.customer_name\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("not a Link field")));
        query("{\"columns\": [{\"as\": \"x\", \"expression\": \"run(total)\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("Unknown function run()")));
        query("{\"columns\": [{\"as\": \"x\", \"expression\": \"total; DROP TABLE x\"}]}")
                .andExpect(status().isBadRequest());
        query("{\"columns\": [{\"expression\": \"title\"}], \"limit\": 5000}")
                .andExpect(status().isBadRequest());
        // A date function on text would only fail on a row that isn't a date: refused while writing it.
        query("{\"columns\": [{\"as\": \"y\", \"expression\": \"year(title)\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("need a date field")));
        query("{\"columns\": [{\"as\": \"y\", \"expression\": \"year('2026-12-31')\"}]}").andExpect(status().isOk());
    }

    @Test
    void aQueryReportShowsAPageWithTotalsAndExportsEveryRow() throws Exception {
        String report = report("""
                {"title": "Invoiced by region", "source": "Query", "document_type": "QueryInvoice", "enabled": 1,
                 "query": %s, "filters": %s}
                """.formatted(quote("""
                {"columns": [{"expression": "customer.region"}, {"as": "invoiced", "expression": "total", "aggregate": "sum"},
                             {"as": "invoices", "aggregate": "count"}],
                 "group_by": ["customer.region"], "order_by": [{"column": "invoiced", "descending": true}]}
                """), quote("""
                [{"fieldname": "status", "label": "Status", "fieldtype": "Select", "options": "Paid\\nDraft"},
                 {"fieldname": "from_date", "label": "From", "fieldtype": "Date", "field": "posting_date", "operator": ">=", "default": "@today-400"}]
                """)));
        as(get("/api/reports/" + report + "/filters")).andExpect(status().isOk())
                .andExpect(jsonPath("$[1].default").value(java.time.LocalDate.now().minusDays(400).toString()));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"Paid\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0]").value("customer.region"))
                .andExpect(jsonPath("$.rows[0]['customer.region']").value("North"))
                .andExpect(jsonPath("$.rows[0].invoiced").value(150.5))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.totals.invoiced").value(180.5))
                .andExpect(jsonPath("$.totals.invoices").value(3))
                .andExpect(jsonPath("$.more").value(false))
                .andExpect(jsonPath("$.labels.invoiced").value("Invoiced"));
        // One row a page: the first page counts and says more follow; the next only says whether more follow.
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"Paid\"}, \"limit\": 1}"))
                .andExpect(jsonPath("$.more").value(true)).andExpect(jsonPath("$.total").value(2));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"Paid\"}, \"offset\": 1, \"limit\": 1}"))
                .andExpect(jsonPath("$.more").value(false)).andExpect(jsonPath("$.total").doesNotExist())
                .andExpect(jsonPath("$.rows[0]['customer.region']").value("South"));
        // The screen's narrow read: no columns, SQL or anything else of the definition.
        as(get("/api/reports/" + report)).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Invoiced by region")).andExpect(jsonPath("$.filters.length()").value(2))
                .andExpect(jsonPath("$.query").doesNotExist());

        String csv = new String(exported(report, "csv", "{\"status\": \"Paid\"}"), java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(csv).endsWith(",Invoiced,Invoices\r\nNorth,150.5,2\r\nSouth,30,1\r\n");
        byte[] excel = exported(report, "xlsx", "{}");
        org.assertj.core.api.Assertions.assertThat(new String(excel, 0, 2, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("PK");
        byte[] pdf = exported(report, "pdf", "{}");
        org.assertj.core.api.Assertions.assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }

    @Test
    void shortNamesWorkAsTheLongOnes() throws Exception {
        String report = report("""
                {"title": "Invoiced by region, short", "source": "Query", "document_type": "QueryInvoice", "enabled": 1,
                 "query": %s, "filters": %s}
                """.formatted(quote("""
                {"cols": [{"expr": "customer.region"}, {"as": "invoiced", "expr": "total", "aggr": "sum"},
                          {"as": "invoices", "agg": "count"}],
                 "group": ["customer.region"], "order": [{"col": "invoiced", "desc": true}]}
                """), quote("""
                [{"fn": "status", "label": "Status", "ft": "Select", "options": "Paid\\nDraft"},
                 {"fn": "from_date", "label": "From", "type": "Date", "field": "posting_date", "op": ">=", "default": "@T-400"}]
                """)));
        as(get("/api/reports/" + report + "/filters")).andExpect(status().isOk())
                .andExpect(jsonPath("$[1].default").value(java.time.LocalDate.now().minusDays(400).toString()));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"Paid\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0]['customer.region']").value("North"))
                .andExpect(jsonPath("$.rows[0].invoiced").value(150.5))
                .andExpect(jsonPath("$.totals.invoices").value(3));
    }

    @Test
    void anSqlReportBindsItsFiltersAndKeepsToTheWorkspace() throws Exception {
        String report = report("""
                {"title": "Paid list", "source": "SQL", "enabled": 1, "sql": %s,
                 "filters": "[{\\"fieldname\\": \\"status\\", \\"label\\": \\"Status\\", \\"fieldtype\\": \\"Data\\", \\"required\\": true}]"}
                """.formatted(quote("SELECT tenant_id, title, total FROM tabQueryInvoice WHERE status = :status AND title <> ':status' ORDER BY title")));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"Paid\"}, \"limit\": 2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns.length()").value(2))
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].title").value("INV-1"))
                .andExpect(jsonPath("$.total").value(3));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("Status is required."));
        // A report that would change data, or reads beyond the workspace, is refused when it is saved.
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Bad\", \"source\": \"SQL\", \"sql\": \"DELETE FROM tabQueryInvoice\"}")).andExpect(status().isBadRequest());
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Wide\", \"source\": \"SQL\", \"sql\": \"SELECT title FROM tabQueryInvoice\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("tenant_id")));
        // A table may be written with or without quotes: it is written as each database needs it.
        String quoted = report("""
                {"title": "Quoted", "source": "SQL", "enabled": 1, "sql": %s}
                """.formatted(quote("SELECT tenant_id, title FROM \"tabQueryInvoice\" ORDER BY title")));
        as(post("/api/reports/" + quoted + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].title").value("INV-1"));
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Empty\", \"source\": \"Query\", \"document_type\": \"QueryInvoice\", \"query\": \"{}\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("choose at least one column")));
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Typo\", \"source\": \"Query\", \"document_type\": \"QueryInvoice\", \"query\": \"{\\\"columns\\\": [{\\\"expression\\\": \\\"totl\\\"}]}\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("no field \"totl\"")));
    }

    @Test
    void anSqlReportFilterLeftEmptyMeansAnyAndAClearedDefaultStaysCleared() throws Exception {
        String report = report("""
                {"title": "Optional status", "source": "SQL", "enabled": 1, "sql": %s,
                 "filters": "[{\\"fieldname\\": \\"status\\", \\"fieldtype\\": \\"Data\\", \\"default\\": \\"Paid\\"}]"}
                """.formatted(quote("SELECT tenant_id, title FROM tabQueryInvoice WHERE (:status IS NULL OR status = :status) ORDER BY title")));
        // Left out: the default applies. Sent empty: no filter, every invoice.
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"status\": \"\"}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(4));
        // Two columns with one name: H2 refuses it as it is saved; PostgreSQL accepts the SELECT, and running it is refused.
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Twice\", \"source\": \"SQL\", \"sql\": \"SELECT tenant_id, title, status AS title FROM tabQueryInvoice\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("TITLE")));
    }

    @Test
    void peopleWhoOnlyRunReportsSeeTheReportsTheyMayRun() throws Exception {
        String runnable = report("""
                {"title": "Invoices", "source": "Query", "enabled": 1, "document_type": "QueryInvoice", "query": %s}
                """.formatted(quote("{\"columns\": [{\"expression\": \"title\"}]}")));
        report("""
                {"title": "Customers", "source": "Query", "enabled": 1, "document_type": "QueryCustomer", "query": %s}
                """.formatted(quote("{\"columns\": [{\"expression\": \"customer_name\"}]}")));
        report("""
                {"title": "Raw", "source": "SQL", "enabled": 1, "sql": %s}
                """.formatted(quote("SELECT tenant_id, title FROM tabQueryInvoice")));
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 8);
        String role = new tools.jackson.databind.ObjectMapper().readTree(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Report reader " + suffix + "\"}")).andReturn().getResponse().getContentAsString()).path("id").asString();
        for (String type : new String[] {"Report", "QueryInvoice"}) {
            as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", \"has_read\": true}")).andExpect(status().isCreated());
        }
        String reader = "reader-" + suffix + "@example.org";
        // A password is set on its own endpoint; sent with the record it would be dropped, so it is refused.
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + reader + "\", \"first_name\": \"Reader\", \"primary_role\": \"" + role + "\", \"password\": \"x\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("/password")));
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + reader + "\", \"first_name\": \"Reader\", \"primary_role\": \"" + role + "\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/document/Report").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", reader))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(runnable)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Customers"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("\"Raw\""))));;

        // Someone who may not read customers can still sort a summary by its customer column: by id, not by title.
        String byCustomer = report("""
                {"title": "By customer", "source": "Query", "enabled": 1, "document_type": "QueryInvoice", "query": %s}
                """.formatted(quote("{\"columns\": [{\"expression\": \"customer\"}, {\"as\": \"n\", \"aggregate\": \"count\"}],"
                + " \"group_by\": [\"customer\"], \"order_by\": [{\"column\": \"customer\"}]}")));
        mvc.perform(post("/api/reports/" + byCustomer + "/rows").contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", reader))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].__sort_0").doesNotExist());
    }

    @Test
    void theBuilderReadsTheFieldsAPersonMayReportOn() throws Exception {
        as(get("/api/reports/fields/QueryInvoice")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fieldname").value("name"))
                .andExpect(jsonPath("$[?(@.fieldname == 'customer')].fieldtype").value(org.hamcrest.Matchers.hasItem("Link")))
                .andExpect(jsonPath("$[?(@.fieldname == 'customer')].options").value(org.hamcrest.Matchers.hasItem("QueryCustomer")))
                .andExpect(jsonPath("$[?(@.fieldname == 'total')].fieldtype").value(org.hamcrest.Matchers.hasItem("Float")));
        as(get("/api/reports/fields/NoSuchType")).andExpect(status().isForbidden());
        // A summary sorted by a Link column follows the records' titles, not their ids, and the sort column stays hidden.
        for (boolean descending : new boolean[] {false, true}) {
            as(post("/api/reports/preview").contentType(MediaType.APPLICATION_JSON).content("""
                    {"document_type": "QueryInvoice", "query": {"columns": [{"expression": "customer"}, {"as": "n", "aggregate": "count"}],
                     "group_by": ["customer"], "order_by": [{"column": "customer", "descending": %s}]}}
                    """.formatted(descending))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.rows[0].customer").value(descending ? "Bolt" : "Acme"))
                    .andExpect(jsonPath("$.rows[0].__sort_0").doesNotExist())
                    .andExpect(jsonPath("$.columns.length()").value(2));
        }
        // A renamed column may be grouped by its field or its name.
        for (String group : new String[] {"customer", "client"}) {
            as(post("/api/reports/preview").contentType(MediaType.APPLICATION_JSON).content("""
                    {"document_type": "QueryInvoice", "query": {"columns": [{"as": "client", "expression": "customer"}, {"expression": "status"},
                     {"as": "n", "aggregate": "count"}], "group_by": ["%s", "status"]}}
                    """.formatted(group))).andExpect(status().isOk()).andExpect(jsonPath("$.rows[0].client").exists());
        }
        // The preview reads an unsaved report as the saved one would: a summary groups by the customer and shows its name.
        as(post("/api/reports/preview").contentType(MediaType.APPLICATION_JSON).content("""
                {"document_type": "QueryInvoice", "query": {"columns": [{"expression": "customer"},
                 {"as": "invoiced", "expression": "total", "aggregate": "sum"}], "group_by": ["customer"],
                 "order_by": [{"column": "invoiced", "descending": true}]}}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].customer").value("Bolt")).andExpect(jsonPath("$.rows[0].invoiced").value(230.0))
                .andExpect(jsonPath("$.labels.invoiced").value("Invoiced"));
    }

    @Autowired private com.baobab.server.report.ReportSchedulesProbe schedules;

    private com.baobab.core.job.JobResult runSchedule(String schedule) throws Exception {
        String started = as(post("/api/reports/schedules/" + schedule + "/run")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String job = com.jayway.jsonpath.JsonPath.read(started, "$.job");
        return com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), () -> {
            awaitResult(job);
            return jobs.result(job).orElseThrow(() -> new AssertionError("The run did not finish: "
                    + jobs.find(job).map(found -> found.getStatus() + " " + found.getData()).orElse("missing")));
        });
    }

    @Test
    void aScheduleSendsTheReportFileThroughItsNotificationRules() throws Exception {
        String report = report("""
                {"title": "Paid invoices", "source": "Query", "enabled": 1, "document_type": "QueryInvoice", "query": %s, "filters": %s}
                """.formatted(quote("{\"columns\": [{\"expression\": \"title\"}, {\"expression\": \"total\"}]}"),
                quote("[{\"fieldname\": \"status\", \"label\": \"Status\", \"fieldtype\": \"Select\", \"options\": \"Paid\\nDraft\"}]")));
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 8);
        String colleague = "colleague-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + colleague + "\", \"first_name\": \"Colleague\"}")).andExpect(status().isCreated());
        String body = """
                {"title": "Paid invoices every weekday", "report": "%s", "enabled": 1, "frequency": "%s", "day_of_month": %d, "at_time": "06:30",
                 "format": "CSV", "filter_values": %s, "run_as": "someone@else.org", "last_status": "forged"}
                """;
        // What a schedule can't be: a day some months lack, filter values that aren't an object.
        as(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON).content(body.formatted(report, "Every month", 30, quote("{}"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("1 to 28")));
        as(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON).content(body.formatted(report, "Every weekday", 1, quote("[1]"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("Filter values")));
        String saved = as(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(report, "Every weekday", 1, quote("{\"status\": \"Paid\"}"))))
                .andExpect(status().isCreated())
                // It runs as whoever saved it; a save can't choose someone else or write a result.
                .andExpect(jsonPath("$.run_as").value(ACTOR))
                .andExpect(jsonPath("$.last_status").doesNotExist())
                .andExpect(jsonPath("$.next_run_at").exists())
                .andReturn().getResponse().getContentAsString();
        String schedule = com.jayway.jsonpath.JsonPath.read(saved, "$.name");
        org.assertj.core.api.Assertions.assertThat(com.baobab.server.report.ReportSchedulesProbe.cron(java.util.Map.of(
                "frequency", "Every weekday", "at_time", "06:30"))).isEqualTo("0 30 6 * * MON-FRI");

        // With no Notification Rule, the file goes to the person it runs as.
        runSchedule(schedule);
        as(get("/api/document/ReportSchedule/" + schedule)).andExpect(status().isOk())
                .andExpect(jsonPath("$.last_status").value("Sent to " + ACTOR + " (no Notification Rule)"));

        // A Report sent rule decides who else gets it; the trigger belongs to Report Schedule rules only.
        String rule = """
                {"rule_name": "%s", "document_type": "%s", "trigger_type": "Report sent", "recipients": "user:%s",
                 "subject": "{{ data.report }}: {{ data.rows }} rows", "conditions": %s, "enabled": 1}
                """;
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON)
                .content(rule.formatted("Wrong " + suffix, "QueryInvoice", colleague, quote("[]"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("Report Schedule")));
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON)
                .content(rule.formatted("Paid invoices to colleague " + suffix, "ReportSchedule", colleague,
                        quote("[[\"name\", \"=\", \"" + schedule + "\"]]")))).andExpect(status().isCreated());

        com.baobab.core.job.JobResult result = runSchedule(schedule);
        as(get("/api/document/ReportSchedule/" + schedule)).andExpect(status().isOk())
                .andExpect(jsonPath("$.last_status").value("Sent by 1 rule to 1 person"))
                .andExpect(jsonPath("$.last_rows").value(3))
                .andExpect(jsonPath("$.last_job").exists());
        // Delivery: the rule that sends it, and both runs, newest first. Activity is written after commit, so wait for it.
        String delivery = "{}";
        for (int i = 0; i < 50; i++) {
            delivery = as(get("/api/reports/schedules/" + schedule + "/delivery")).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            if (com.jayway.jsonpath.JsonPath.<Integer>read(delivery, "$.runs.length()") >= 2) break;
            Thread.sleep(100);
        }
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<String>read(delivery, "$.rules[0].recipients[0]")).isEqualTo("user:" + colleague);
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<String>read(delivery, "$.runs[0].result")).isEqualTo("Sent by 1 rule to 1 person");
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<Integer>read(delivery, "$.runs[0].rows")).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<String>read(delivery, "$.runs[0].file")).isEqualTo(result.name());
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<String>read(delivery, "$.runs[1].result")).startsWith("Sent to " + ACTOR);
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<String>read(delivery, "$.rules[0].rule_name")).startsWith("Paid invoices to colleague");
        org.assertj.core.api.Assertions.assertThat(com.jayway.jsonpath.JsonPath.<Integer>read(delivery, "$.hidden_rules")).isZero();
        // Someone who may not read the schedule learns nothing about who gets it.
        mvc.perform(get("/api/reports/schedules/" + schedule + "/delivery").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", colleague))
                .andExpect(result1 -> org.assertj.core.api.Assertions.assertThat(result1.getResponse().getStatus()).isIn(403, 404));
        // The colleague may download the file, through the share the run made; it holds the paid invoices only.
        String csv = mvc.perform(get("/api/core/files/" + result.name() + "/content").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", colleague))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(csv).contains("INV-1").contains("INV-4").doesNotContain("INV-3");
        com.baobab.core.security.TenantContext.runAs(com.baobab.core.security.TenantContext.system(TENANT), () -> {
            for (int i = 0; i < 10; i++) worker.runNext();
        });
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + BaobabSqlDialect.H2.tableName("tabUserNotification")
                + " WHERE tenant_id = ? AND owner = ? AND reference_type = ? AND title = ?", Integer.class, TENANT, colleague, "ReportSchedule",
                "Paid invoices: 3 rows")).isEqualTo(1);

        // Due now: the minute's sweep queues it once, however many times it runs.
        jdbc.update("UPDATE " + BaobabSqlDialect.H2.tableName("tabReportSchedule") + " SET next_run_at = ? WHERE name = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), schedule);
        int first = com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), () -> schedules.queueDue(java.time.Instant.now()));
        int again = com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), () -> schedules.queueDue(java.time.Instant.now()));
        org.assertj.core.api.Assertions.assertThat(first).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(again).isZero();
    }

    @Test
    void aScheduleRunsAsTheWorkspaceOnlyForThoseWithTheRight() throws Exception {
        String report = report("""
                {"title": "All invoices", "source": "Query", "enabled": 1, "document_type": "QueryInvoice", "query": %s}
                """.formatted(quote("{\"columns\": [{\"expression\": \"title\"}]}")));
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 8);
        String role = new tools.jackson.databind.ObjectMapper().readTree(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Scheduler " + suffix + "\"}")).andReturn().getResponse().getContentAsString()).path("id").asString();
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"Report\", \"has_read\": true}")).andExpect(status().isCreated());
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"QueryInvoice\", \"has_read\": true, \"actions\": \"export\"}")).andExpect(status().isCreated());
        String schedulePermission = com.jayway.jsonpath.JsonPath.read(as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"ReportSchedule\", \"has_read\": true, \"has_write\": true, \"has_create\": true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        String scheduler = "scheduler-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + scheduler + "\", \"first_name\": \"Scheduler\", \"primary_role\": \"" + role + "\"}"))
                .andExpect(status().isCreated());
        String body = """
                {"title": "Everything %s", "report": "%s", "enabled": 0, "frequency": "Every day", "at_time": "06:00",
                 "format": "CSV", "filter_values": "{}", "run_scope": "%s"}
                """;
        // Without Report Schedule's Run as the workspace right: as themselves only.
        mvc.perform(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(suffix, report, "The workspace"))
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", scheduler))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.detail", containsString("Run as workspace right")));
        mvc.perform(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(suffix + " mine", report, "The person who saves it"))
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", scheduler))
                .andExpect(status().isCreated());
        // An administrator has the right; the run reads as the workspace and the file goes to them to open.
        String saved = as(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(suffix + " all", report, "The workspace")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.run_scope").value("The workspace"))
                .andReturn().getResponse().getContentAsString();
        String schedule = com.jayway.jsonpath.JsonPath.read(saved, "$.name");
        com.baobab.core.job.JobResult result = runSchedule(schedule);
        as(get("/api/document/ReportSchedule/" + schedule)).andExpect(status().isOk())
                .andExpect(jsonPath("$.last_status").value("Sent to " + ACTOR + " (no Notification Rule)"));
        as(get("/api/core/files/" + result.name() + "/content")).andExpect(status().isOk())
                .andExpect(content().string(containsString("INV-1")));

        // Given the right, the scheduler saves one; the right is checked again at each run, so taking it away stops it.
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/RolePermission/" + schedulePermission)
                .contentType(MediaType.APPLICATION_JSON).content("{\"actions\": \"run_as_workspace\"}")).andExpect(status().isOk());
        String theirs = mvc.perform(post("/api/document/ReportSchedule").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(suffix + " theirs", report, "The workspace"))
                        .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", scheduler))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String theirSchedule = com.jayway.jsonpath.JsonPath.read(theirs, "$.name");
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/RolePermission/" + schedulePermission)
                .contentType(MediaType.APPLICATION_JSON).content("{\"actions\": \"\"}")).andExpect(status().isOk());
        String started = as(post("/api/reports/schedules/" + theirSchedule + "/run")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String job = com.jayway.jsonpath.JsonPath.read(started, "$.job");
        com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), () -> {
            for (int i = 0; i < 30 && worker.runNext(); i++) { }
            return null;
        });
        as(get("/api/document/ReportSchedule/" + theirSchedule)).andExpect(status().isOk())
                .andExpect(jsonPath("$.last_status", containsString("no longer has the Run as workspace right")));
    }

    @Test
    void anAppReportPagesThroughItsOwnCode() throws Exception {
        as(get("/api/reports/sources")).andExpect(status().isOk()).andExpect(jsonPath("$['test.squares']").value("Squares"));
        String report = report("{\"title\": \"Squares\", \"source\": \"App\", \"app_report\": \"test.squares\", \"enabled\": 1}");
        as(get("/api/reports/" + report + "/filters")).andExpect(jsonPath("$[0].fieldname").value("up_to"));
        as(post("/api/reports/" + report + "/rows").contentType(MediaType.APPLICATION_JSON).content("{\"filters\": {\"up_to\": 5}, \"offset\": 2, \"limit\": 2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].number").value(3)).andExpect(jsonPath("$.rows[0].square").value(9))
                .andExpect(jsonPath("$.rows.length()").value(2)).andExpect(jsonPath("$.total").value(5));
        String csv = new String(exported(report, "csv", "{\"up_to\": 3}"), java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(csv).isEqualTo("\uFEFFNumber,Square\r\n1,1\r\n2,4\r\n3,9\r\n");
        as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Missing\", \"source\": \"App\", \"app_report\": \"test.nothing\"}")).andExpect(status().isBadRequest());
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class Squares {
        @org.springframework.context.annotation.Bean
        com.baobab.core.report.BaobabReportSource squares() {
            return new com.baobab.core.report.BaobabReportSource() {
                public String key() { return "test.squares"; }
                public String title() { return "Squares"; }
                public java.util.List<com.baobab.core.report.ReportFilter> filters() {
                    return java.util.List.of(com.baobab.core.report.ReportFilter.of("up_to", "Up to", "Int").defaultValue(10));
                }
                public com.baobab.core.report.ReportPage page(java.util.Map<String, Object> filters, int offset, int limit) {
                    int upTo = Integer.parseInt(String.valueOf(filters.get("up_to")));
                    java.util.List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
                    for (int n = offset + 1; n <= Math.min(upTo, offset + limit); n++) rows.add(new java.util.LinkedHashMap<String, Object>(java.util.Map.of("number", n, "square", n * n)));
                    rows.forEach(row -> { Object square = row.remove("square"); row.put("square", square); });
                    return new com.baobab.core.report.ReportPage(java.util.List.of("number", "square"), rows, (long) upTo, java.util.Map.of());
                }
            };
        }
    }

    @Test
    void aListExportsWithItsFiltersOrderAndLinkTitles() throws Exception {
        String csv = new String(finished("/api/reports/list/QueryInvoice/export", """
                {"format": "csv", "columns": [{"key": "title", "label": "Invoice"}, {"key": "customer", "label": "Customer"},
                                              {"key": "total", "label": "Total"}],
                 "filters": [["status", "=", "Paid"]], "order_by": "total", "descending": true}
                """), java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(csv).isEqualTo("\uFEFFInvoice,Customer,Total\r\nINV-1,Acme,100\r\nINV-2,Acme,50.5\r\nINV-4,Bolt,30\r\n");
        byte[] excel = finished("/api/reports/list/QueryInvoice/export", "{\"format\": \"xlsx\", \"columns\": [{\"key\": \"title\", \"label\": \"Invoice\"}]}");
        org.assertj.core.api.Assertions.assertThat(new String(excel, 0, 2, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("PK");
        // Sheets of two rows here (baobab.reports.excel-sheet-rows=2): every invoice is in the file, over as many sheets as it takes.
        long invoices = jdbc.queryForObject("SELECT COUNT(*) FROM " + BaobabSqlDialect.H2.tableName("tabQueryInvoice"), Long.class);
        org.assertj.core.api.Assertions.assertThat(sheets(excel)).isEqualTo((invoices + 1) / 2).isGreaterThan(1);
        // A filter on a linked record's field, as Desk's list sends it.
        String north = new String(finished("/api/reports/list/QueryInvoice/export", """
                {"format": "csv", "columns": [{"key": "title", "label": "Invoice"}], "filters": [["customer.region", "=", "South"]]}
                """), java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(north).isEqualTo("\uFEFFInvoice\r\nINV-4\r\nINV-3\r\n");
        as(post("/api/reports/list/QueryInvoice/export").contentType(MediaType.APPLICATION_JSON)
                .content("{\"format\": \"csv\", \"columns\": [{\"key\": \"totl\", \"label\": \"Total\"}]}"))
                .andExpect(status().isBadRequest());
        as(post("/api/reports/list/NoSuchType/export").contentType(MediaType.APPLICATION_JSON)
                .content("{\"format\": \"csv\", \"columns\": [{\"key\": \"title\", \"label\": \"Title\"}]}"))
                .andExpect(status().isForbidden());
    }

    private String report(String json) throws Exception {
        var response = as(post("/api/document/Report").contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        String created = response.getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(created, "$.name");
    }

    /** Starts an export, runs background jobs until it is done, and downloads the file as the person who asked. */
    @org.springframework.beans.factory.annotation.Autowired com.baobab.core.progress.BaobabProgressTracker progress;

    private byte[] exported(String report, String format, String filters) throws Exception {
        return finished("/api/reports/" + report + "/export", "{\"format\": \"" + format + "\", \"filters\": " + filters + "}");
    }

    private byte[] finished(String path, String body) throws Exception {
        String started = as(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String job = com.jayway.jsonpath.JsonPath.read(started, "$.job");
        com.baobab.core.job.JobResult result = com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), () -> {
            awaitResult(job);
            var done = jobs.result(job).orElseThrow(() -> new AssertionError("The export did not finish: "
                    + jobs.find(job).map(found -> found.getStatus() + " " + found.getData()).orElse("missing")));
            // The person who asked saw it live; the last word says how many rows were written.
            var shown = progress.of("export:" + job).read().orElseThrow();
            org.assertj.core.api.Assertions.assertThat(shown.state()).isEqualTo(com.baobab.core.progress.ProgressState.State.DONE);
            org.assertj.core.api.Assertions.assertThat(shown.message()).contains("rows exported");
            org.assertj.core.api.Assertions.assertThat(shown.owner()).isNotBlank();
            // A list is counted first, so its progress had a total to show a percent against.
            if (path.contains("/list/")) {
                org.assertj.core.api.Assertions.assertThat(shown.total()).isGreaterThanOrEqualTo(0);
                org.assertj.core.api.Assertions.assertThat(shown.percent()).isEqualTo(100);
            }
            return done;
        });
        return as(get("/api/core/files/" + result.name() + "/content")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    /** How many worksheets an .xlsx holds. */
    private static long sheets(byte[] xlsx) throws java.io.IOException {
        // Read through the zip's directory, as Excel does: a streamed .xlsx writes each entry's size after its data.
        java.nio.file.Path file = java.nio.file.Files.createTempFile("export", ".xlsx");
        try {
            java.nio.file.Files.write(file, xlsx);
            try (var zip = new java.util.zip.ZipFile(file.toFile())) {
                return zip.stream().filter(entry -> entry.getName().matches("xl/worksheets/sheet\\d+\\.xml")).count();
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    private static String quote(String value) {
        return "\"" + value.strip().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private ResultActions query(String body) throws Exception {
        return as(post("/api/query/QueryInvoice").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void customer(String name, String region) throws Exception {
        as(post("/api/document/QueryCustomer").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customer_name\": \"" + name + "\", \"region\": \"" + region + "\"}"))
                .andExpect(status().isCreated());
    }

    private void invoice(String title, String customer, String total, String discount, String status, String currency) throws Exception {
        String id = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM " + BaobabSqlDialect.H2.tableName("tabQueryCustomer")
                + " WHERE customer_name = ?", String.class, customer);
        as(post("/api/document/QueryInvoice").contentType(MediaType.APPLICATION_JSON).content("""
                {"title": "%s", "customer": "%s", "total": %s, %s "status": "%s", "currency": "%s", "posting_date": "2026-12-05"}
                """.formatted(title, id, total, discount.isEmpty() ? "" : "\"discount\": " + discount + ",", status, currency)))
                .andExpect(status().isCreated());
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR));
    }

    private void design() throws Exception {
        type("QueryCustomer", "customer_name", """
                { "field_id": "customer_name", "fieldname": "customer_name", "label": "Customer Name", "fieldtype": "Data",
                  "required": true, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                { "field_id": "region", "fieldname": "region", "label": "Region", "fieldtype": "Data",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": true }
                """, """
                { "id": "customer_name", "fieldname": "customer_name", "label": "Customer Name", "fieldtype": "Data" },
                { "id": "region", "fieldname": "region", "label": "Region", "fieldtype": "Data", "virtual": true }
                """);
        type("QueryInvoice", "title", """
                { "field_id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data",
                  "required": true, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                { "field_id": "customer", "fieldname": "customer", "label": "Customer", "fieldtype": "Link", "options": "QueryCustomer",
                  "required": false, "indexed": true, "in_list_view": false, "unique": false, "virtual": false },
                { "field_id": "total", "fieldname": "total", "label": "Total", "fieldtype": "Float",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                { "field_id": "discount", "fieldname": "discount", "label": "Discount", "fieldtype": "Float",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": true },
                { "field_id": "status", "fieldname": "status", "label": "Status", "fieldtype": "Data",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                { "field_id": "currency", "fieldname": "currency", "label": "Currency", "fieldtype": "Data",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": true },
                { "field_id": "posting_date", "fieldname": "posting_date", "label": "Posting Date", "fieldtype": "Date",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                { "field_id": "pin", "fieldname": "pin", "label": "Pin", "fieldtype": "Password",
                  "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false }
                """, """
                { "id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data" },
                { "id": "customer", "fieldname": "customer", "label": "Customer", "fieldtype": "Link", "options": "QueryCustomer" },
                { "id": "total", "fieldname": "total", "label": "Total", "fieldtype": "Float" },
                { "id": "discount", "fieldname": "discount", "label": "Discount", "fieldtype": "Float", "virtual": true },
                { "id": "status", "fieldname": "status", "label": "Status", "fieldtype": "Data" },
                { "id": "currency", "fieldname": "currency", "label": "Currency", "fieldtype": "Data", "virtual": true },
                { "id": "posting_date", "fieldname": "posting_date", "label": "Posting Date", "fieldtype": "Date" },
                { "id": "pin", "fieldname": "pin", "label": "Pin", "fieldtype": "Password" }
                """);
    }

    private void type(String name, String autonameField, String fields, String formFields) throws Exception {
        as(put("/api/core/document/" + name + "/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "%1$s", "module": "testapp", "description": "%1$s",
                    "metadata": { "autoname": "field:%2$s" },
                    "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "main_column", "fields": [ %4$s ] }] }]
                  },
                  "extracted_schema": {
                    "document_type": "%1$s", "resource_label": "%1$s", "module": "testapp",
                    "table_name": "tab%1$s", "tenant_scoped": true, "track_changes": false, "is_child_table": false,
                    "autoname": "field:%2$s",
                    "fields": [ %3$s ]
                  }
                }
                """.formatted(name, autonameField, fields, formFields)))
                .andExpect(status().isOk());
    }

    /** Runs jobs until {@code job} has a result, for up to 30 seconds: the server's own worker may have claimed it first. */
    private void awaitResult(String job) {
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (jobs.result(job).isEmpty() && System.nanoTime() < until) {
            if (!worker.runNext()) java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
        }
    }

}
