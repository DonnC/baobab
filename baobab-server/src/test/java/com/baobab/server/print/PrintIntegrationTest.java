package com.baobab.server.print;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.jayway.jsonpath.JsonPath;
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

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** A record prints from its form or a Print Layout, as HTML or PDF, without hidden fields, scripts or template escapes. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PrintIntegrationTest {

    private static final String ACTOR = "developer@baobab.local";
    private static final String TENANT = "tenant-alpha";
    private static final String TABLE = "tabPrintNote";

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        design();
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName(TABLE));
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabPrintLayout") + " WHERE document_type = 'PrintNote'");
    }

    @Test
    void aRecordPrintsFromItsFormWithoutHiddenFieldsOrScripts() throws Exception {
        create("Fuel claim", "1234.5", "internal only", "<p>Paid <b>now</b></p><script>alert(1)</script>");

        String html = as(get("/api/print/PrintNote/Fuel claim"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'none'")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("Fuel claim", "Amount", "<b>now</b>").doesNotContain("internal only", "<script", "alert(1)");

        as(get("/api/print/PrintNote/layouts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("From the form"))
                .andExpect(jsonPath("$[0].isDefault").value(true));
    }

    @Test
    void aRecordPrintsAsAPdf() throws Exception {
        create("Taxi claim", "20", "x", "<p>ok</p>");
        byte[] pdf = as(get("/api/print/PrintNote/Taxi claim").param("format", "pdf").param("download", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }

    @Test
    void aDefaultPrintLayoutIsUsedAndUnsafeTemplatesAreRefused() throws Exception {
        create("Hotel claim", "99", "x", "<p>ok</p>");
        layout("Claim slip", "<h1>Slip for ${doc.title}</h1><p>[${raw.pin!}]</p>", true).andExpect(status().isCreated());

        String html = as(get("/api/print/PrintNote/Hotel claim")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<h1>Slip for Hotel claim</h1>", "[]").doesNotContain("4321-top");
        String fromForm = as(get("/api/print/PrintNote/Hotel claim").param("layout", "")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(fromForm).contains("Slip for Hotel claim");

        // A second default for the same document is refused, not swapped in.
        layout("Other slip", "<p>${doc.title}</p>", true).andExpect(status().isBadRequest());
        // Templates cannot reach Java classes.
        layout("Escape", "<#assign x = \"freemarker.template.utility.Execute\"?new()>${x(\"id\")}", false)
                .andExpect(status().isBadRequest());
        as(get("/api/print/PrintNote/Hotel claim").param("layout", "No such layout")).andExpect(status().isNotFound());
    }

    @Test
    void aFormInStepsPrintsEveryStepWithItsTableTotalsUnderTheDefaultLetterhead() throws Exception {
        designSteps();
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabPrintSteps"));
        as(post("/api/document/PrintSteps").contentType(MediaType.APPLICATION_JSON).content("""
                {"title": "Trip", "purpose": "Audit", "lines": [
                  {"item": "Fuel", "amount": 100.5, "rate": 2},
                  {"item": "Meals", "amount": 49.5, "rate": 3}
                ]}
                """)).andExpect(status().isCreated());

        String html = as(get("/api/print/PrintSteps/Trip")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<h1 class=\"step\">Details</h1>", "<h1 class=\"step\">Costs</h1>", "Audit", "Item", "Fuel", "Meals",
                "<tfoot>", ">150<");
        // Baobab's own letterhead is the workspace's default, with the brand colour put in.
        assertThat(html).contains("<div class=\"letterhead\">", "class=\"letterfoot\"", "height:4px; background:#").doesNotContain("branding.color", "branding.name");
        // Amounts are added up; rates are not.
        assertThat(html).doesNotContain(">5<");
    }

    @Test
    void aLayoutsOwnLetterheadKeepsItsStylesAndLosesWhatCouldRunOrReachOut() throws Exception {
        designSteps();
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabPrintSteps"));
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabPrintLayout") + " WHERE document_type = 'PrintSteps'");
        jdbc.update("DELETE FROM " + BaobabSqlDialect.H2.tableName("tabLetterhead") + " WHERE title = 'Campaign'");
        String header = "<table style=\"width:100%\"><tr><td style=\"color:#0f5132\">{{ branding.name }} Head Office</td>"
                + "<td><img src=\"{{branding.logo}}\"></td></tr></table><script>alert(1)</script><p onclick=\"x()\" style=\"background:url(https://evil.test/a)\">Hi</p>";
        String created = as(post("/api/document/Letterhead").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Campaign\", \"is_default\": 0, \"header\": " + quote(header) + ", \"footer\": \"<b>Registered</b> no. 1234\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String letterhead = String.valueOf(com.baobab.core.utils.BaobabJsonUtils.toMap(created).get("name"));
        as(post("/api/document/PrintLayout").contentType(MediaType.APPLICATION_JSON).content("""
                {"title": "Lettered", "document_type": "PrintSteps", "enabled": 1, "is_default": 0, "paper": "A4",
                 "orientation": "Portrait", "margin_mm": 15, "letterhead": %s}
                """.formatted(quote(letterhead)))).andExpect(status().isCreated());
        as(post("/api/document/PrintSteps").contentType(MediaType.APPLICATION_JSON).content("{\"title\": \"Letter\", \"purpose\": \"Audit\"}"))
                .andExpect(status().isCreated());

        String html = as(get("/api/print/PrintSteps/Letter").param("layout", "Lettered")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<div class=\"letterhead\">", "color:#0f5132", "Head Office", "<b>Registered</b> no. 1234", ">Hi<");
        // No Branding logo is set and the product is still Baobab, so Baobab's logo is placed; nothing that runs or fetches survives.
        assertThat(html).contains("Baobab Head Office", "<img src=\"data:image/png;base64,");
        assertThat(html).doesNotContain("branding.logo", "branding.name", "<script", "onclick", "evil.test", "alert(1)");

        // One default letterhead: making a second one default is refused while the first is.
        as(put("/api/document/Letterhead/" + letterhead).contentType(MediaType.APPLICATION_JSON).content("{\"is_default\": 1}"))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("is already the default letterhead")));
        // The form's Preview shows a letterhead as typed, on a sample page.
        String preview = as(post("/api/print/letterhead-preview").contentType(MediaType.APPLICATION_JSON)
                .content("{\"header\": \"<b>Top</b> {{ branding.name }}\", \"footer\": \"Bottom\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(preview).contains("<b>Top</b> Baobab", "Bottom", "The record prints here.");
    }

    private void designSteps() throws Exception {
        as(put("/api/core/document/PrintSteps/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "PrintSteps", "module": "testapp", "is_stepper": true, "metadata": { "autoname": "field:title" },
                    "sections": [],
                    "steps": [
                      { "id": "s1", "title": "Details", "sections": [{ "id": "a", "columns": [{ "id": "a1", "fields": [
                        { "id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data" },
                        { "id": "purpose", "fieldname": "purpose", "label": "Purpose", "fieldtype": "Data" } ] }] }] },
                      { "id": "s2", "title": "Costs", "sections": [{ "id": "b", "columns": [{ "id": "b1", "fields": [
                        { "id": "lines", "fieldname": "lines", "label": "Lines", "fieldtype": "Table", "table_fields": [
                          { "id": "item", "fieldname": "item", "label": "Item", "fieldtype": "Data" },
                          { "id": "amount", "fieldname": "amount", "label": "Amount", "fieldtype": "Float" },
                          { "id": "rate", "fieldname": "rate", "label": "Rate", "fieldtype": "Float" } ] } ] }] }] }
                    ]
                  },
                  "extracted_schema": {
                    "document_type": "PrintSteps", "resource_label": "Print Steps", "module": "testapp",
                    "table_name": "tabPrintSteps", "tenant_scoped": true, "track_changes": false, "is_child_table": false,
                    "autoname": "field:title",
                    "fields": [
                      { "field_id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data",
                        "required": true, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                      { "field_id": "purpose", "fieldname": "purpose", "label": "Purpose", "fieldtype": "Data",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "lines", "fieldname": "lines", "label": "Lines", "fieldtype": "Table",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false }
                    ]
                  }
                }
                """)).andExpect(status().isOk());
    }

    @Test
    void aDesignPrintsItsBlocksSideBySideWithConditionsAndNeverAHiddenField() throws Exception {
        create("Fuel claim", "1234.5", "internal only", "<p>Paid now</p>");
        String design = """
                {"body": [
                  {"type": "heading", "text": "Claim for {{ title }}"},
                  {"type": "field", "field": "title", "width": "half"},
                  {"type": "field", "field": "amount", "width": "half", "align": "right"},
                  {"type": "field", "field": "secret_note"},
                  {"type": "text", "text": "Over the limit: {{ amount }}", "print_if": {"field": "amount", "op": ">", "value": "1000"}},
                  {"type": "text", "text": "Under the limit", "print_if": {"field": "amount", "op": "<=", "value": "1000"}},
                  {"type": "divider"},
                  {"type": "approvals", "boxed": true},
                  {"type": "signoff", "lines": "Prepared by\\nApproved by", "width": "two_thirds"}
                ]}
                """;
        designLayout("Designed", design).andExpect(status().isCreated());

        String html = as(get("/api/print/PrintNote/Fuel claim").param("layout", "Designed")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<h2>Claim for Fuel claim</h2>", "width:50%", "text-align:right", "Over the limit: 1,234.5",
                "design-divider", "class=\"box\"", "No decisions yet", "sign-line", "Prepared by", "Approved by", "width:66.66%")
                .doesNotContain("Under the limit", "internal only", "4321-top");
    }

    @Test
    void anHtmlBlockPrintsATemplateBesideOtherBlocksAndAnUnsafeOneIsRefused() throws Exception {
        create("Html claim", "75", "internal only", "<p>ok</p>");
        designLayout("Html design", "{\"body\": [{\"type\": \"heading\", \"text\": \"Claim\"},"
                + " {\"type\": \"html\", \"html\": \"<p class='own'>${doc.title} for <#if doc.title?length gt 3>a lot<#else>a little</#if></p>\"}]}")
                .andExpect(status().isCreated());
        as(get("/api/print/PrintNote/Html claim").param("layout", "Html design")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<h2>Claim</h2>")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<p class='own'>Html claim for a lot</p>")));
        designLayout("Html unsafe", "{\"body\": [{\"type\": \"html\", \"html\": \"<#assign x = 'freemarker.template.utility.Execute'?new()>${x('id')}\"}]}")
                .andExpect(status().isBadRequest());
        designLayout("Html empty", "{\"body\": [{\"type\": \"html\", \"html\": \" \"}]}")
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("write the HTML it prints")));
    }

    @Test
    void aDesignWithAPasswordOrAnUnknownFieldIsRefused() throws Exception {
        designLayout("Pin", "{\"body\": [{\"type\": \"field\", \"field\": \"pin\"}]}").andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("is a password and never prints")));
        designLayout("Nope", "{\"body\": [{\"type\": \"field\", \"field\": \"nothing\"}]}").andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("nothing is not a field of")));
        designLayout("Odd", "{\"body\": [{\"type\": \"chart\"}]}").andExpect(status().isBadRequest());
    }

    @Test
    void aStarterDesignComesFromTheForm() throws Exception {
        String design = as(get("/api/print/PrintNote/design-from-form")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(design).contains("\"type\":\"fields\"", "\"title\"", "\"amount\"", "\"body\"")
                .doesNotContain("\"pin\"", "\"secret_note\"");
        // It saves and prints as it is.
        designLayout("From form", design).andExpect(status().isCreated());
        create("Bus claim", "5", "x", "<p>ok</p>");
        as(get("/api/print/PrintNote/Bus claim").param("layout", "From form")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Bus claim")));
    }

    private ResultActions designLayout(String title, String design) throws Exception {
        String json = """
                {"title": %s, "document_type": "PrintNote", "enabled": 1, "is_default": 0, "paper": "A4",
                 "orientation": "Portrait", "margin_mm": 15, "design": %s}
                """.formatted(quote(title), quote(design));
        return as(post("/api/document/PrintLayout").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void aLayoutPrintsFieldsOfALinkedRecordAsThePersonMayReadThem() throws Exception {
        String letterhead = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM " + BaobabSqlDialect.H2.tableName("tabLetterhead")
                + " WHERE tenant_id = ? AND letterhead_key = 'baobab-company'", String.class, TENANT);
        as(post("/api/document/PrintNote").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"Linked claim\", \"amount\": 5, \"letterhead\": \"" + letterhead + "\"}"))
                .andExpect(status().isCreated());

        // The same paths in REST, for any client: a path that reaches nothing is left out.
        as(get("/api/document/PrintNote/Linked claim/linked").param("paths", "letterhead.title,amount.x,letterhead.nothing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['letterhead.title']").value("Baobab (company)"))
                .andExpect(jsonPath("$['amount.x']").doesNotExist())
                .andExpect(jsonPath("$['letterhead.nothing']").doesNotExist());

        layout("Linked slip", "<p>From ${linked.letterhead.title}</p>", false).andExpect(status().isCreated());
        String html = as(get("/api/print/PrintNote/Linked claim").param("layout", "Linked slip")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<p>From Baobab (company)</p>");
    }

    @Test
    void aTemplateReadsAnotherRecordByNameAndWritesAmountsInWords() throws Exception {
        create("Lookup source", "1234.5", "internal only", "<p>source</p>");
        create("Lookup claim", "1234.5", "internal only", "<p>claim</p>");
        layout("Lookup slip", "<p>From ${record(\"PrintNote\", \"Lookup source\").title} at ${record(\"PrintNote\", \"Lookup source\").amount}</p>"
                + "<p>Missing: ${(record(\"PrintNote\", \"No such note\").title)!\"none\"}</p>"
                + "<p>Pin: ${(record(\"PrintNote\", \"Lookup source\").pin)!\"never\"}</p>"
                + "<p>${amountInWords(raw.amount, \"USD\")}</p><p>${amountInWords(raw.amount, \"rand\", \"cents\")}</p>", false)
                .andExpect(status().isCreated());
        String html = as(get("/api/print/PrintNote/Lookup claim").param("layout", "Lookup slip")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<p>From Lookup source at 1,234.5</p>", "<p>Missing: none</p>", "<p>Pin: never</p>",
                "One thousand two hundred and thirty-four US dollars and fifty cents",
                "One thousand two hundred and thirty-four rand and fifty cents").doesNotContain("4321-top");

        // A printout reads at most 20 other records, so a loop can't read a whole table.
        layout("Greedy slip", "<#list 1..21 as i>${(record(\"PrintNote\", \"Note \" + i).title)!}</#list>", false)
                .andExpect(status().isCreated());
        as(get("/api/print/PrintNote/Lookup claim").param("layout", "Greedy slip"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("at most 20 other records")));
    }

    @Test
    void aReceiptLayoutPrintsOnOneRollPageAsLongAsTheReceipt() throws Exception {
        create("Till slip", "12.5", "x", "<p>ok</p>");
        as(post("/api/document/PrintLayout").contentType(MediaType.APPLICATION_JSON).content(
                "{\"title\": \"Till 80\", \"document_type\": \"PrintNote\", \"enabled\": 1, \"is_default\": 0, \"paper\": \"Receipt 80mm\","
                        + " \"orientation\": \"Portrait\", \"margin_mm\": 5, \"body\": \"<p>Total ${doc.amount}</p>\"}"))
                .andExpect(status().isCreated());
        String html = as(get("/api/print/PrintNote/Till slip").param("layout", "Till 80")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<meta name=\"baobab-roll-width\" content=\"80\">").doesNotContain("counter(pages)");

        byte[] pdf = as(get("/api/print/PrintNote/Till slip").param("layout", "Till 80").param("format", "pdf"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (org.apache.pdfbox.pdmodel.PDDocument document = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            org.apache.pdfbox.pdmodel.common.PDRectangle size = document.getPage(0).getMediaBox();
            double mm = 25.4 / 72;
            assertThat(size.getWidth() * mm).isBetween(79.0, 81.0);
            assertThat(size.getHeight() * mm).isBetween(20.0, 150.0); // as long as the receipt, not a sheet
        }
    }

    @Test
    void qrCodesAndBarcodesPrintFromTemplatesAndDesignsAndDrawOverRest() throws Exception {
        create("Coded claim", "42", "x", "<p>ok</p>");
        layout("Coded", "<img data-barcode=\"qr\" data-value=\"https://example.com/v/${document.name}&amp;x=1\" data-size=\"25\">"
                + "<img data-barcode=\"ean_13\" data-value=\"ABC\">", false).andExpect(status().isCreated());
        as(get("/api/print/PrintNote/Coded claim").param("layout", "Coded")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("src=\"data:image/png;base64,")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("width:25.0mm")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("12 or 13 digits")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("data-barcode"))));

        designLayout("Coded design", "{\"body\": [{\"type\": \"barcode\", \"format\": \"code_128\", \"field\": \"title\","
                + " \"size\": 50, \"show_value\": true}, {\"type\": \"barcode\", \"text\": \"ref {{ title }}\"}]}")
                .andExpect(status().isCreated());
        as(get("/api/print/PrintNote/Coded claim").param("layout", "Coded design")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("width:50.0mm")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("letter-spacing:1px\">Coded claim</span>")));
        designLayout("Bad code", "{\"body\": [{\"type\": \"barcode\", \"format\": \"aztec\", \"text\": \"x\"}]}")
                .andExpect(status().isBadRequest());

        as(get("/api/barcode").param("text", "INV-1").param("size", "120")).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        as(get("/api/barcode").param("text", "INV-1").param("format", "code_128").param("type", "svg")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.startsWith("<svg")));
        as(get("/api/barcode").param("text", "ABC").param("format", "ean_13")).andExpect(status().isBadRequest());
    }

    @Test
    void theFormPrintsWhenChosenEvenOverADefaultAndTemplatesSeeRichTextAndSingleQuotedCodes() throws Exception {
        create("Chosen claim", "7", "x", "<p><b>Rich</b> words</p>");
        layout("House style", "<div>HOUSE ${doc.body?no_esc}</div><img data-barcode='qr' data-value='Q-1'>", true)
                .andExpect(status().isCreated());
        String byDefault = as(get("/api/print/PrintNote/Chosen claim")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(byDefault).contains("HOUSE <p><b>Rich</b> words</p>", "src=\"data:image/png;base64,").doesNotContain("data-barcode");
        as(get("/api/print/PrintNote/Chosen claim").param("layout", "form")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("HOUSE"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Chosen claim")));
        as(get("/api/print/PrintNote/layouts")).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("form"));
        layout("From the form", "<p>x</p>", false).andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("kept for printing from the form")));
    }

    private void create(String title, String amount, String secret, String body) throws Exception {
        String json = """
                {"title": %s, "amount": %s, "secret_note": %s, "body": %s, "pin": "4321-top"}
                """.formatted(quote(title), amount, quote(secret), quote(body));
        as(post("/api/document/PrintNote").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isCreated());
    }

    private ResultActions layout(String title, String body, boolean isDefault) throws Exception {
        String json = """
                {"title": %s, "document_type": "PrintNote", "enabled": 1, "is_default": %d, "paper": "A4",
                 "orientation": "Portrait", "margin_mm": 15, "body": %s}
                """.formatted(quote(title), isDefault ? 1 : 0, quote(body));
        return as(post("/api/document/PrintLayout").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR));
    }

    private void design() throws Exception {
        as(put("/api/core/document/PrintNote/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "PrintNote", "module": "testapp", "description": "Print Note",
                    "metadata": { "autoname": "field:title" },
                    "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "main_column", "fields": [
                      { "id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data" },
                      { "id": "amount", "fieldname": "amount", "label": "Amount", "fieldtype": "Float" },
                      { "id": "secret_note", "fieldname": "secret_note", "label": "Secret Note", "fieldtype": "Data", "hidden": true },
                      { "id": "body", "fieldname": "body", "label": "Body", "fieldtype": "Text Editor" },
                      { "id": "pin", "fieldname": "pin", "label": "Pin", "fieldtype": "Password" },
                      { "id": "letterhead", "fieldname": "letterhead", "label": "Letterhead", "fieldtype": "Link", "options": "Letterhead" }
                    ] }] }]
                  },
                  "extracted_schema": {
                    "document_type": "PrintNote", "resource_label": "Print Note", "module": "testapp",
                    "table_name": "%s", "tenant_scoped": true, "track_changes": false, "is_child_table": false,
                    "autoname": "field:title",
                    "fields": [
                      { "field_id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data",
                        "required": true, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                      { "field_id": "amount", "fieldname": "amount", "label": "Amount", "fieldtype": "Float",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "secret_note", "fieldname": "secret_note", "label": "Secret Note", "fieldtype": "Data",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "body", "fieldname": "body", "label": "Body", "fieldtype": "Text Editor",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "pin", "fieldname": "pin", "label": "Pin", "fieldtype": "Password",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "letterhead", "fieldname": "letterhead", "label": "Letterhead", "fieldtype": "Link", "options": "Letterhead",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false }
                    ]
                  }
                }
                """.formatted(TABLE)))
                .andExpect(status().isOk());
    }
}
