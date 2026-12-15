package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabDocumentControllerTest {

    // Filesystem generation is covered separately with disposable workspaces.
    @MockitoBean
    private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;

    @MockitoSpyBean
    private BaobabGeneratorService generatorService;

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        jdbcTemplate.execute("DELETE FROM tabFile");
        jdbcTemplate.execute("DELETE FROM tabTimesheet");
        jdbcTemplate.execute("DELETE FROM tabSubTaskItem");
        jdbcTemplate.execute("DELETE FROM tabProject");
        jdbcTemplate.execute("DELETE FROM tabTask");
    }

    @Test
    void shouldPreserveExistingChecklistWhenPortalUpdatesOnlyStatus() throws Exception {
        String created = mockMvc.perform(post("/api/document/Task")
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("""
                    {"subject":"Portal checklist regression","status":"Open","priority":"High",
                     "due_date":"2026-10-05","sub_task_items":[
                       {"title":"Verify consent","status":"Todo"},
                       {"title":"Review evidence","status":"Todo"}]}
                    """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String name = com.jayway.jsonpath.JsonPath.read(created, "$.name");
        mockMvc.perform(put("/api/document/Task/{name}", name)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("{\"status\":\"Done\"}"))
                .andDo(result -> {
                    if (result.getResponse().getStatus() >= 500) {
                        throw new AssertionError("Checklist update failed", result.getResolvedException());
                    }
                })
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Done"))
                .andExpect(jsonPath("$.sub_task_items", hasSize(2)));
    }

    private String createListedTask(String subject, String childItems) throws Exception {
        String created = mockMvc.perform(post("/api/document/Task")
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("""
                    {"subject":"%s","status":"Open","priority":"High","sub_task_items":[%s]}
                    """.formatted(subject, childItems)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(created, "$.name");
    }

    @Test
    void shouldRefuseAnUpdateBasedOnAStaleVersion() throws Exception {
        String name = createListedTask("Versioned task", "");
        String first = mockMvc.perform(put("/api/document/Task/{name}", name)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("{\"status\":\"Working\",\"version\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Number version = com.jayway.jsonpath.JsonPath.read(first, "$.version");
        org.assertj.core.api.Assertions.assertThat(version.longValue()).isEqualTo(1L);

        mockMvc.perform(put("/api/document/Task/{name}", name)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("{\"status\":\"Done\",\"version\":0}"))
                .andExpect(status().isConflict());
        mockMvc.perform(put("/api/document/Task/{name}", name)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("{\"status\":\"Done\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
    }

    @Test
    void shouldNotLetAnUpdatePayloadRetargetAnotherDocument() throws Exception {
        String target = createListedTask("Edited task", "");
        String other = createListedTask("Untouched task", "");
        String otherId = jdbcTemplate.queryForObject("SELECT id FROM tabTask WHERE name = ?", String.class, other);

        mockMvc.perform(put("/api/document/Task/{name}", target)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                .contentType("application/json").content("""
                    {"subject":"Changed","id":"%s","name":"renamed","created_by":"someone@else"}
                    """.formatted(otherId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(target))
                .andExpect(jsonPath("$.created_by").value(ACTOR));

        mockMvc.perform(get("/api/document/Task/{name}", other)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("Untouched task"));
        mockMvc.perform(get("/api/document/Task/renamed")
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldDeleteChildRowsWithTheirParent() throws Exception {
        String name = createListedTask("Task with checklist", """
                {"title":"One","status":"Todo"},{"title":"Two","status":"Todo"}""");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/document/Task/{name}", name)
                .header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabSubTaskItem", Long.class)).isZero();
    }

    @Test
    void shouldCreateAndRetrieveTaskThroughGenericDocumentApi() throws Exception {
        String userResponse = mockMvc.perform(post("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "email": "manager@example.com",
                                  "first_name": "Branch",
                                  "last_name": "Manager"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String assignedUserId = com.jayway.jsonpath.JsonPath.read(userResponse, "$.id");

        String responseBody = mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Prepare collections report",
                                  "status": "Open",
                                  "priority": "High",
                                  "description": "Use yesterday's branch figures",
                                  "assigned_to": "%s"
                                }
                                """.formatted(assignedUserId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", matchesPattern("TSK-\\d{4}-\\d{5}")))
                .andExpect(jsonPath("$.created_at").exists())
                .andExpect(jsonPath("$.modified_at").exists())
                .andExpect(jsonPath("$.subject").value("Prepare collections report"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String name = com.jayway.jsonpath.JsonPath.read(responseBody, "$.name");

        mockMvc.perform(get("/api/document/Task/{name}", name)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.created_at").exists())
                .andExpect(jsonPath("$.modified_at").exists())
                .andExpect(jsonPath("$.description").value("Use yesterday's branch figures"))
                .andExpect(jsonPath("$.assigned_to").value(assignedUserId));
    }

    @Test
    void shouldListOnlyTenantOwnedDocumentsThroughGenericDocumentApi() throws Exception {
        createTask("tenant-alpha", "Alpha 1");
        createTask("default", "Default 1");

        mockMvc.perform(get("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].created_at").exists())
                .andExpect(jsonPath("$[0].modified_at").exists())
                .andExpect(jsonPath("$[0].subject").value("Alpha 1"));
    }

    @Test
    void shouldApplyDirectQueryFiltersWhenListingCommentAttachmentsThroughGenericDocumentApi() throws Exception {
        String firstCommentId = createComment();
        String secondCommentId = createComment();

        mockMvc.perform(multipart("/api/core/files/upload")
                        .file(new MockMultipartFile(
                                "file",
                                "comment-a.txt",
                                "text/plain",
                                "attachment A".getBytes(StandardCharsets.UTF_8)))
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "Comment")
                        .param("documentId", firstCommentId)
                        .param("isPrivate", "true"))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/api/core/files/upload")
                        .file(new MockMultipartFile(
                                "file",
                                "comment-b.txt",
                                "text/plain",
                                "attachment B".getBytes(StandardCharsets.UTF_8)))
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "Comment")
                        .param("documentId", secondCommentId)
                        .param("isPrivate", "true"))
                .andExpect(status().isCreated());

                mockMvc.perform(get("/api/document/File")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("attached_to_type", "Comment")
                        .param("attached_to_id", firstCommentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].file_name").value("comment-a.txt"))
                .andExpect(jsonPath("$[0].attached_to_type").value("Comment"))
                .andExpect(jsonPath("$[0].attached_to_id").value(firstCommentId));
    }

    private String createComment() throws Exception {
        return com.jayway.jsonpath.JsonPath.read(mockMvc.perform(post("/api/document/Comment")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {"comment_type": "Comment", "reference_type": "Task", "reference_id": "TASK-1",
                                 "comment_by": "developer", "content": "See attachment"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    @Test
    void shouldKeepLegacyResourceAliasWorkingDuringRename() throws Exception {
        mockMvc.perform(post("/api/resource/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Compatibility smoke test"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("Open"))
                .andExpect(jsonPath("$.priority").value("Medium"));
    }

    @Test
    void shouldListProjectDocumentsAfterPersistingDateBackedFields() throws Exception {
        mockMvc.perform(post("/api/document/Project")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "project_name": "Core Platform Refresh",
                                  "status": "Planning",
                                  "start_date": "2026-06-12",
                                  "end_date": "2026-06-30",
                                  "description": "Stabilize the project list flow."
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.project_name").value("Core Platform Refresh"));

        mockMvc.perform(get("/api/document/Project")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].project_name").value("Core Platform Refresh"))
                .andExpect(jsonPath("$[0].start_date").exists());
    }

    @Test
    void shouldCreateAndListCustomDocumentImmediatelyAfterAuthoringSave() throws Exception {
        mockMvc.perform(put("/api/core/document/FieldVisit/authoring")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "vant_schema": {
                                    "name": "FieldVisit",
                                    "module": "task",
                                    "description": "Field Visit",
                                    "sections": [
                                      {
                                        "id": "main-section",
                                        "columns_count": 2,
                                        "columns": [
                                          {
                                            "id": "left-column",
                                            "fields": [
                                              {
                                                "id": "task_name",
                                                "fieldname": "task_name",
                                                "label": "Task Name",
                                                "fieldtype": "Data",
                                                "in_list_view": true
                                              }
                                            ]
                                          },
                                          {
                                            "id": "right-column",
                                            "fields": [
                                              {
                                                "id": "attended_to",
                                                "fieldname": "attended_to",
                                                "label": "Attended To?",
                                                "fieldtype": "Check",
                                                "in_list_view": true
                                              }
                                            ]
                                          }
                                        ]
                                      }
                                    ],
                                    "actions": {
                                      "submit": {
                                        "label": "Save",
                                        "visible": true,
                                        "type": "primary"
                                      }
                                    }
                                  },
                                  "extracted_schema": {
                                    "document_type": "FieldVisit",
                                    "resource_label": "Field Visit",
                                    "module": "task",
                                    "table_name": "tabFieldVisit",
                                    "tenant_scoped": true,
                                    "track_changes": true,
                                    "is_child_table": false,
                                    "fields": [
                                      {
                                        "field_id": "task_name",
                                        "fieldname": "task_name",
                                        "label": "Task Name",
                                        "fieldtype": "Data",
                                        "required": false,
                                        "indexed": false,
                                        "in_list_view": true,
                                        "unique": false,
                                        "virtual": false
                                      },
                                      {
                                        "field_id": "attended_to",
                                        "fieldname": "attended_to",
                                        "label": "Attended To?",
                                        "fieldtype": "Check",
                                        "required": false,
                                        "indexed": false,
                                        "in_list_view": true,
                                        "unique": false,
                                        "virtual": false
                                      }
                                    ]
                                  }
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/document/FieldVisit")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "task_name": "Follow up tenant onboarding",
                                  "attended_to": true
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.task_name").value("Follow up tenant onboarding"))
                .andExpect(jsonPath("$.attended_to").value(true));

        mockMvc.perform(get("/api/document/FieldVisit")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].task_name").value("Follow up tenant onboarding"))
                .andExpect(jsonPath("$[0].attended_to").value(true));
    }

    @Test
    void shouldUpdateTaskWithChildTableRowsThroughGenericDocumentApi() throws Exception {
        String responseBody = mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Hydrate sub tasks",
                                  "status": "Open",
                                  "priority": "High",
                                  "sub_task_items": []
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String taskName = com.jayway.jsonpath.JsonPath.read(responseBody, "$.name");

        mockMvc.perform(put("/api/document/Task/{name}", taskName)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Hydrate sub tasks",
                                  "status": "Open",
                                  "priority": "High",
                                  "sub_task_items": [
                                    {
                                      "title": "Review loan checklist",
                                      "status": "Todo",
                                      "notes": "Needs branch confirmation"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sub_task_items", hasSize(1)))
                .andExpect(jsonPath("$.sub_task_items[0].title").value("Review loan checklist"))
                .andExpect(jsonPath("$.sub_task_items[0].status").value("Todo"));

        mockMvc.perform(get("/api/document/Task/{name}", taskName)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sub_task_items", hasSize(1)))
                .andExpect(jsonPath("$.sub_task_items[0].title").value("Review loan checklist"));
    }

    @Test
    void shouldSurfaceChildTableValidationMessageWhenSubTaskDueDateExceedsParentTask() throws Exception {
        String responseBody = mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Hydrate sub tasks",
                                  "status": "Open",
                                  "priority": "High",
                                  "due_date": "2026-06-16",
                                  "sub_task_items": []
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String taskName = com.jayway.jsonpath.JsonPath.read(responseBody, "$.name");

        mockMvc.perform(put("/api/document/Task/{name}", taskName)
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Hydrate sub tasks",
                                  "status": "Open",
                                  "priority": "High",
                                  "due_date": "2026-06-16",
                                  "sub_task_items": [
                                    {
                                      "title": "Review loan checklist",
                                      "status": "Todo",
                                      "due_date": "2026-07-04",
                                      "notes": "Needs branch confirmation"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Sub task due date cannot be after the parent task due date."))
                .andExpect(jsonPath("$.code").value("ERR-VAL-001"));
    }

    @Test
    void shouldNormalizeSignatureAndAttachPayloadsBeforePersistingProject() throws Exception {
        MockMultipartFile attachment = new MockMultipartFile(
                "file",
                "loan-brief.pdf",
                "application/pdf",
                "project brief".getBytes(StandardCharsets.UTF_8));

        String uploadResponse = mockMvc.perform(multipart("/api/core/files/upload")
                        .file(attachment)
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .param("documentType", "Project")
                        .param("attachmentDraftId", "draft-project-001")
                        .param("isPrivate", "true"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String uploadUrl = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.url");
        String uploadFileId = com.jayway.jsonpath.JsonPath.read(uploadResponse, "$.fileId");

        mockMvc.perform(post("/api/document/Project")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "__baobab_attachment_draft_id": "draft-project-001",
                                  "project_name": "FileProject",
                                  "status": "Planning",
                                  "start_date": "2026-06-16",
                                  "end_date": "2026-06-19",
                                  "description": "Project carrying media",
                                  "sign_off": "data:image/png;base64,aGVsbG8=",
                                  "brd": {
                                    "name": "loan-brief.pdf",
                                    "url": "%s",
                                    "fileId": "%s"
                                  }
                                }
                                """.formatted(uploadUrl, uploadFileId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sign_off", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$.brd", hasKey("fileId")))
                .andExpect(jsonPath("$.brd.url", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$.brd.downloadUrl", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/download\\?tenant=tenant-alpha.*")));

        mockMvc.perform(get("/api/document/Project/{name}", "FileProject")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sign_off", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$.brd", hasKey("fileId")))
                .andExpect(jsonPath("$.brd.url", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$.brd.downloadUrl", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/download\\?tenant=tenant-alpha.*")));

        mockMvc.perform(get("/api/document/Project")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sign_off", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$[0].brd", hasKey("fileId")))
                .andExpect(jsonPath("$[0].brd.url", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/content\\?tenant=tenant-alpha.*")))
                .andExpect(jsonPath("$[0].brd.downloadUrl", matchesPattern(".*/api/core/files/[0-9a-fA-F-]{36}/download\\?tenant=tenant-alpha.*")));

        Integer fileCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabFile", Integer.class);
        org.junit.jupiter.api.Assertions.assertNotNull(fileCount);
        org.junit.jupiter.api.Assertions.assertTrue(fileCount >= 1);
    }

    private void createTask(String tenantId, String subject) throws Exception {
        mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", tenantId)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "%s",
                                  "status": "Open",
                                  "priority": "Medium"
                                }
                                """.formatted(subject)))
                .andExpect(status().isCreated());
    }
}
