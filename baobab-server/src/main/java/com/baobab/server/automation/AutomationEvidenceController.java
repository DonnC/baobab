package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.server.files.BaobabFileService;
import java.security.MessageDigest;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Run references reuse normal File and asynchronously written ExceptionLog records. */
@RestController
@RequestMapping(value="/api/automation/runs/{id}",headers="X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name="baobab.automation.enabled",havingValue="true")
public class AutomationEvidenceController extends AutomationEndpoint {
    private final AutomationEngine engine;
    private final JdbcAutomationStore store;
    private final ObjectProvider<AutomationWorkerGrant> grants;
    private AutomationCatalog catalog;
    @Autowired(required=false)
    void catalog(AutomationCatalog value) { catalog = value; }
    private final BaobabExceptionLogger logger;
    private final BaobabFileService files;
    public AutomationEvidenceController(AutomationEngine engine, JdbcAutomationStore store, ObjectProvider<AutomationWorkerGrant> grants,
            BaobabExceptionLogger logger, BaobabFileService files) {
        this.engine=engine; this.store=store; this.grants=grants; this.logger=logger; this.files=files;
    }
    public record EvidenceRequest(String assignmentId,String incarnation,String messageId,String title,String fileId,
                                  String message,String exceptionClass,String stackTrace) {}
    @PostMapping("/artifacts") public AutomationRun.Evidence artifact(@PathVariable String id,@RequestBody EvidenceRequest body) {
        return append(id,body,"file");
    }
    @PostMapping("/exceptions") public AutomationRun.Evidence exception(@PathVariable String id,@RequestBody EvidenceRequest body) {
        return append(id,body,"exception");
    }
    private AutomationRun.Evidence append(String id,EvidenceRequest body,String kind) {
        if(body.messageId()==null || !body.messageId().matches("[a-zA-Z0-9_.-]{1,120}") || body.title()==null || body.title().isBlank() || body.title().length()>140
            || size(body.message())>4000 || size(body.stackTrace())>32000 || size(body.exceptionClass())>200)
            throw new IllegalArgumentException("Invalid evidence payload");
        AutomationAuthorization.assigned(engine,grants,catalog,id,body.assignmentId());
        String fingerprint;
        try { fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
            JsonMapper.builderWithJackson2Defaults().build().writeValueAsBytes(List.of(kind,body)))); }
        catch(Exception e) { throw new IllegalArgumentException("Invalid evidence",e); }
        var result=new AtomicReference<AutomationRun.Evidence>();
        var log=new AtomicReference<BaobabExceptionLogger.ExceptionLogCommand>();
        store.mutate(TenantContext.requireTenantId(),id,run -> {
            var previous=run.evidence.stream().filter(e -> e.messageId().equals(body.messageId())).findFirst();
            if(previous.isPresent()) {
                if(!previous.get().digest().equals(fingerprint)) throw new IllegalStateException("Conflicting evidence message");
                result.set(previous.get()); return;
            }
            if(run.active==null || !run.active.id().equals(body.assignmentId()) || !run.active.incarnation().equals(body.incarnation())
                || !Instant.parse(run.active.expiresAt()).isAfter(Instant.now()))
                throw new IllegalStateException("Evidence requires a live owned assignment");
            if(run.evidence.size()>=100) throw new IllegalStateException("Run evidence limit reached");
            String reference;
            if(kind.equals("file")) {
                var fileId=UUID.fromString(body.fileId());
                var access=files.access(fileId); // Tenant-scoped normal file storage.
                if(!TenantContext.requireCurrent().userId().equals(access.owner()) || !access.privateFile())
                    throw new BaobabPermissionDeniedException("Only the worker's own private files can be referenced");
                reference=fileId.toString();
            } else {
                UUID entryId=UUID.randomUUID(); reference=entryId.toString();
                log.set(BaobabExceptionLogger.ExceptionLogCommand.builder(body.title()).entryId(entryId).source("automation")
                    .referenceType("AutomationRun").referenceId(UUID.fromString(id)).message(body.message())
                    .exceptionClass(body.exceptionClass()).stackTrace(body.stackTrace())
                    .requestDetails(Map.of("runId",id,"node",run.node,"worker",run.active.worker(),"operationKey",run.operationKey)).build());
            }
            var entry=new AutomationRun.Evidence(body.messageId(),fingerprint,kind,body.title(),reference,run.node,Instant.now().truncatedTo(ChronoUnit.MICROS).toString(),run.active.worker());
            run.evidence.add(entry); result.set(entry);
        });
        if(log.get()!=null) logger.logAsync(log.get()); // Published only after the run-reference transaction commits.
        return result.get();
    }
    private static int size(String value) { return value==null?0:value.length(); }
}
