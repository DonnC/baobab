package com.baobab.server.audit;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.*;
import com.baobab.core.security.*;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.exception.*;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.BaobabDocumentResponseFormatter;
import com.baobab.server.api.BaobabListFilters;
import com.baobab.server.api.DocumentListProjection;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Installation failures are a separately granted scope, never a client-selected tenant. */
@RestController
@RequestMapping("/api/audit")
public class AuditReadController {
    private final AuthorizedDocumentWriter writer;
    private final BaobabSecurityService security;
    private final DocumentListProjection projection;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabDocumentResponseFormatter formatter;
    private final BaobabFieldPolicies policies;
    private final BaobabListFilters listFilters;
    public static final String SUMMARY=String.join(",","name",AuditFields.OCCURRED_AT,AuditFields.ACTION,AuditFields.CATEGORY,AuditFields.OUTCOME,
            AuditFields.ACTOR,AuditFields.ACTOR_KIND,AuditFields.REFERENCE_TYPE,AuditFields.REFERENCE_ID,AuditFields.REFERENCE_NAME,AuditFields.REQUEST_ID);
    public AuditReadController(AuthorizedDocumentWriter writer,BaobabSecurityService security,DocumentListProjection projection,
            DocumentService<BaobabDocument> documents,
            BaobabDocumentResponseFormatter formatter, BaobabFieldPolicies policies,
            BaobabListFilters listFilters) {
        this.writer=writer;this.security=security;this.projection=projection;this.documents=documents;this.formatter=formatter;this.policies=policies;this.listFilters=listFilters;
    }
    @GetMapping("/installation")
    public List<Map<String,Object>> installation(@RequestParam(defaultValue="0") int offset,@RequestParam(required=false) String filters) {
        writer.require(BaobabConstants.Resources.AUDIT_EVENT,"READ");
        if(!security.hasDocumentPermission(BaobabConstants.Resources.AUDIT_EVENT,AuditFields.READ_INSTALLATION))
            throw new BaobabPermissionDeniedException("Installation security audit access is required");
        if(offset<0 || offset>1000000) throw new BaobabValidationException("Invalid audit offset");
        var execution=TenantContext.requireCurrent();
        var selection=new ArrayList<>(writer.conditions(BaobabConstants.Resources.AUDIT_EVENT));
        selection.addAll(listFilters.parse(BaobabConstants.Resources.AUDIT_EVENT,filters));
        // Keep the reader identity/policies; change only the explicitly authorized storage partition.
        return TenantContext.callAs(new TenantExecution(AuditRequestFilter.INSTALLATION_SCOPE,execution.userId(),execution.roles(),false),()->
            projection.read(BaobabConstants.Resources.AUDIT_EVENT,SUMMARY,selection,new ListOrder(AuditFields.OCCURRED_AT,true),25,offset));
    }

    @GetMapping("/access")
    public Map<String,Boolean> access() {
        return Map.of("replay",security.hasDocumentPermission(BaobabConstants.Resources.AUDIT_EVENT,AuditFields.REPLAY),
                "read",security.hasDocumentPermission(BaobabConstants.Resources.AUDIT_EVENT,"READ"),
                "installation",security.hasDocumentPermission(BaobabConstants.Resources.AUDIT_EVENT,AuditFields.READ_INSTALLATION));
    }
    @GetMapping("/installation/{name}")
    public Map<String,Object> installationEntry(@PathVariable String name) {
        writer.require(BaobabConstants.Resources.AUDIT_EVENT,"READ");
        if(!security.hasDocumentPermission(BaobabConstants.Resources.AUDIT_EVENT,AuditFields.READ_INSTALLATION))
            throw new BaobabPermissionDeniedException("Installation security audit access is required");
        var execution=TenantContext.requireCurrent();
        return TenantContext.callAs(new TenantExecution(AuditRequestFilter.INSTALLATION_SCOPE,execution.userId(),execution.roles(),false),()->
                formatter.format(BaobabConstants.Resources.AUDIT_EVENT,documents.toDocumentMap(BaobabConstants.Resources.AUDIT_EVENT,
                    writer.find(BaobabConstants.Resources.AUDIT_EVENT,name).orElseThrow(()->new BaobabNotFoundException("AuditEvent",name)))));
    }
    private BaobabDocument target(String type,String name) {
        writer.require(type,"READ");
        return writer.find(type,name).orElseThrow(()->new BaobabNotFoundException(type,name));
    }
    @GetMapping("/document/{type}/{name}")
    public List<Map<String,Object>> forDocument(@PathVariable String type,@PathVariable String name,
            @RequestParam(defaultValue="0") int offset) {
        if(offset<0 || offset>1000000) throw new BaobabValidationException("Invalid activity offset");
        var target=target(type,name);
        var filters=new ArrayList<>(writer.conditions(BaobabConstants.Resources.AUDIT_EVENT));
        filters.add(new FilterCriterion(AuditFields.CATEGORY,SqlFilterOperator.NE,AuditCategory.REQUEST.name()));
        filters.add(new FilterCriterion(AuditFields.REFERENCE_TYPE,SqlFilterOperator.EQ,type));
        filters.add(new FilterCriterion(AuditFields.REFERENCE_ID,SqlFilterOperator.EQ,target.getId().toString()));
        return projection.read(BaobabConstants.Resources.AUDIT_EVENT,SUMMARY,filters,ListOrder.descending(AuditFields.OCCURRED_AT),25,offset);
    }
    @GetMapping("/document/{type}/{name}/versions")
    public List<Map<String,Object>> versions(@PathVariable String type,@PathVariable String name,
            @RequestParam(defaultValue="0") int offset) {
        if(offset<0 || offset>1000000) throw new BaobabValidationException("Invalid activity offset");
        var target=target(type,name);
        writer.require(BaobabConstants.Resources.VERSION,"READ");
        var filters=new ArrayList<FilterCriterion>();
        filters.add(new FilterCriterion(BaobabConstants.VersionFields.REFERENCE_TYPE,SqlFilterOperator.EQ,type));
        filters.add(new FilterCriterion(BaobabConstants.VersionFields.REFERENCE_ID,SqlFilterOperator.EQ,target.getId().toString()));
        filters.addAll(writer.conditions(BaobabConstants.Resources.VERSION,filters));
        return documents.getList(BaobabConstants.Resources.VERSION,filters,ListOrder.descending(BaobabConstants.FIELD_CREATED_AT),21,offset).stream().map(version->{
            var safe=formatter.format(BaobabConstants.Resources.VERSION,documents.toDocumentMap(BaobabConstants.Resources.VERSION,version));
            safe.put(BaobabConstants.VersionFields.CHANGES,policies.historicalChanges(type,safe.get(BaobabConstants.VersionFields.CHANGES)));
            return safe;
        }).toList();
    }
    @GetMapping("/document/{type}/{name}/versions/{version}")
    public Map<String,Object> version(@PathVariable String type,@PathVariable String name,@PathVariable String version) {
        var target=target(type,name);
        writer.require(BaobabConstants.Resources.VERSION,"READ");
        var row=writer.find(BaobabConstants.Resources.VERSION,version)
                .orElseThrow(()->new BaobabNotFoundException("Version",version));
        if (!type.equals(String.valueOf(row.fieldValue(BaobabConstants.VersionFields.REFERENCE_TYPE)))
                || !target.getId().toString().equals(String.valueOf(row.fieldValue(BaobabConstants.VersionFields.REFERENCE_ID))))
            throw new BaobabNotFoundException("Version",version);
        var safe=formatter.format(BaobabConstants.Resources.VERSION,documents.toDocumentMap(BaobabConstants.Resources.VERSION,row));
        safe.put(BaobabConstants.VersionFields.CHANGES,policies.historicalChanges(type,safe.get(BaobabConstants.VersionFields.CHANGES)));
        return safe;
    }

}
