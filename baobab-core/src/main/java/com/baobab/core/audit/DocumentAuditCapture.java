package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.*;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.utils.BaobabConstants;
import java.util.Objects;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;
import static com.baobab.core.utils.BaobabConstants.*;

/** Semantic events submit after commit; Version retains transactional ownership of field diffs. */
@Component
@DependsOn("auditTrailService")
public class DocumentAuditCapture {
    public DocumentAuditCapture(HookManager hooks, BResourceRegistry registry, AuditRecorder recorder, List<AuditCapturePolicy> policies) {
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, (document, context) -> {
            if(Resources.BACKGROUND_JOB.equals(context.documentType()) && policies.stream().allMatch(policy->policy.captureDocument(context.documentType()))) {
                String status=String.valueOf(((BaobabDocument)document).fieldValue(JobFields.STATUS));
                String old=context.oldDocument()==null?null:String.valueOf(context.oldDocument().fieldValue(JobFields.STATUS));
                String action=context.oldDocument()==null?AuditFields.JOB_QUEUED:!Objects.equals(status,old) && JOB_STATUS_COMPLETED.equals(status)?AuditFields.JOB_COMPLETED:
                        !Objects.equals(status,old) && JOB_STATUS_FAILED.equals(status)?AuditFields.JOB_FAILED:null;
                if(action!=null) recorder.record(AuditEventRequest.builder().action(action).category(AuditCategory.JOB)
                        .outcome(JOB_STATUS_FAILED.equals(status)?AuditOutcome.FAILED:AuditOutcome.COMPLETED)
                        .referenceType(Resources.BACKGROUND_JOB).referenceId(document.getId().toString()).referenceName(document.getName())
                        .operationId(document.getName()).initiator(document.getOwner()).source("job").build());
                return;
            }
            if(context.oldDocument()!=null && registry.getRequired(context.documentType()).trackChanges()
                    && !context.sharedState().containsKey(AuditFields.VERSION_ID)) return;
            if(capture(context.documentType(), registry, policies))
                recorder.record(AuditEventRequest.builder()
                    .category(AuditCategory.DOCUMENT).action(context.oldDocument()==null?AuditFields.DOCUMENT_CREATED:AuditFields.DOCUMENT_UPDATED)
                    .referenceType(context.documentType()).referenceId(document.getId().toString()).referenceName(document.getName())
                    .operationId(AuditExecutionContext.current().map(state->state.operationId!=null?state.operationId:state.requestId).orElse(context.requestId())).source(registry.getRequired(context.documentType()).module())
                    .details(context.sharedState().containsKey(AuditFields.VERSION_ID)?Map.of(AuditFields.VERSION_ID,context.sharedState().get(AuditFields.VERSION_ID)):null).build());
        });
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, (document, context) -> {
            if(capture(context.documentType(), registry, policies))
                recorder.record(AuditEventRequest.builder().category(AuditCategory.DOCUMENT).action(AuditFields.DOCUMENT_DELETED)
                    .referenceType(context.documentType()).referenceId(document.getId().toString()).referenceName(document.getName())
                    .operationId(AuditExecutionContext.current().map(state->state.operationId!=null?state.operationId:state.requestId).orElse(context.requestId())).source(registry.getRequired(context.documentType()).module()).build());
        });
    }
    private boolean capture(String type,BResourceRegistry registry,List<AuditCapturePolicy> policies) {
        return type!=null && !BaobabConstants.Resources.SERVER_MANAGED.contains(type)
                && registry.find(type).isPresent() && policies.stream().allMatch(policy->policy.captureDocument(type));
    }
}
