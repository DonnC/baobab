package com.baobab.loan_manager.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.loan_manager.service.LoanService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component("loanManagerProjectHooks")
public class ProjectHooks {

    private static final String FIELD_PROJECT_NAME = "project_name";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String STATUS_ACTIVE = "Active";
    private static final String STATUS_DONE = "Done";
    private static final Set<String> LOAN_SIGNAL_TOKENS = Set.of("loan", "collections", "recovery");

    private final LoanService loanService;
    private final RealtimeService realtimeService;

    public ProjectHooks(LoanService loanService, RealtimeService realtimeService) {
        this.loanService = loanService;
        this.realtimeService = realtimeService;
    }

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC, order = 80)
    public void observeTaskProjectLifecycle(BaobabDocument document, HookContext context) {
        log.info(
                "Loan manager, project after-save documentType={} documentName={} documentId={} context={}",
                context.documentType(),
                context.documentName(),
                context.documentId(),
                context);
        String projectName = context.value(FIELD_PROJECT_NAME, String.class);
        String status = context.value(FIELD_STATUS, String.class);
        String description = context.value(FIELD_DESCRIPTION, String.class);

        if (!context.hasChanged(FIELD_STATUS) || !isLoanOperationsProject(projectName, description)) {
            return;
        }
        if (!STATUS_ACTIVE.equalsIgnoreCase(status) && !STATUS_DONE.equalsIgnoreCase(status)) {
            return;
        }

        loanService.recordExternalProjectMilestone(projectName, status, context);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("external_document_type", context.documentType());
        payload.put("external_document_name", context.documentName());
        payload.put(FIELD_PROJECT_NAME, projectName);
        payload.put(FIELD_STATUS, status);
        realtimeService.publish(RealtimeDispatchRequest.builder()
                .tenantId(context.tenantId())
                .destination("/topic/loan/projects")
                .category("loan.project.milestone")
                .title("Loan operations project milestone")
                .message("Project " + projectName + " moved to " + status + ".")
                .actionUrl("/desk/project/" + context.documentName())
                .payload(payload)
                .build());

        log.info("Loan manager observed external project milestone {}", context);
    }

    private boolean isLoanOperationsProject(String projectName, String description) {
        String haystack = ((projectName == null ? "" : projectName) + " " + (description == null ? "" : description))
                .toLowerCase();
        return LOAN_SIGNAL_TOKENS.stream().anyMatch(haystack::contains);
    }
}
