package com.baobab.server.imports;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.*;
import com.baobab.core.importing.*;
import com.baobab.core.metadata.*;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.security.*;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.files.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

@Service
public class ImportService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ImportService.class);
    private static final Set<String> SYSTEM = Set.of("id","name","tenant_id","owner","created_by","created_at","modified_by","modified_at","docstatus","version","parent_id","parenttype","parentfield","idx");
    private static final Set<String> ACTIVE = Set.of("Uploaded","Checking","Running");
    private final ImportStore store;
    private final ObjectMapper mapper;
    private final ImportFileReader reader;
    private final BResourceRegistry registry;
    private final AuthorizedDocumentWriter writer;
    private final BaobabFieldPolicies policies;
    private final BaobabSecurityService security;
    private final BaobabFileService files;
    private final BaobabListQueryPlanner sql;
    private final BaobabDocumentAuthoringService authoring;

    public ImportService(ImportStore store, ObjectMapper mapper, ImportFileReader reader, BResourceRegistry registry,
            AuthorizedDocumentWriter writer, BaobabFieldPolicies policies, BaobabSecurityService security,
            BaobabFileService files, BaobabListQueryPlanner sql, BaobabDocumentAuthoringService authoring) {
        this.store=store; this.mapper=mapper.copy().setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS); this.reader=reader; this.registry=registry; this.writer=writer;
        this.policies=policies; this.security=security; this.files=files; this.sql=sql; this.authoring=authoring;
    }
    public List<Map<String,Object>> fields(String type, String mode) {
        authorize(type,mode); var result=new ArrayList<Map<String,Object>>();
        if ("Update".equals(mode)) result.add(Map.of("fieldname","_target","label","Record name or ID","required",true,"fieldtype","data"));
        for (var f:eligible(type)) {
            var entry=new LinkedHashMap<String,Object>(); entry.put("fieldname",f.fieldname()); entry.put("label",f.label());
            entry.put("required",f.required()); entry.put("fieldtype",f.fieldtype().toValue()); entry.put("options",f.options()); entry.put("default",f.defaultValue());
            result.add(entry);
        }
        return result;
    }
    public Map<String,Object> create(String type, String mode, MultipartFile file, String sheet, String delimiter) {
        authorize(type,mode);
        if (file.getSize()<=0 || file.getSize()>ImportFileReader.MAX_BYTES) throw bad("Choose a non-empty file up to 5 MiB");
        String name=Optional.ofNullable(file.getOriginalFilename()).orElse("");
        if (name.length()>255 || !name.toLowerCase(Locale.ROOT).matches(".*\\.(csv|xlsx)")) throw bad("Choose a CSV or XLSX file");
        if (sheet != null && sheet.length()>255) throw bad("Worksheet name is too long");
        if (delimiter==null || delimiter.length()!=1 || ",;\t".indexOf(delimiter.charAt(0))<0) throw bad("Choose comma, semicolon or tab");
        var execution=TenantContext.requireCurrent();
        if (execution.systemMode()) throw bad("An import needs a submitting user");
        // Provider identities without persisted membership cannot be safely reauthorized by the worker.
        var identity=security.resolveFreshSnapshot(execution.tenantId(),execution.userId());
        if (!BaobabSecurityService.isActiveUser(identity)) throw bad("Background imports require an active persisted user membership");
        String id=UUID.randomUUID().toString();
        var media=files.uploadPrivateSource(file);
        store.jdbc.update("INSERT INTO baobab_import_run (id,tenant_id,actor,document_type,mode,state,file_id,file_name,sheet,delimiter,headers_json,mapping_json,clear_json,total,created_at) VALUES (?,?,?,?,?,'Uploaded',?,?,?,?,?,'{}','[]',0,?)",
            id,execution.tenantId(),execution.userId(),type,mode,media.fileId(),name,sheet,delimiter,"[]",System.currentTimeMillis());
        return status(id);
    }
    public List<Map<String,Object>> list(String type) {
        writer.require(type,"READ"); var who=TenantContext.requireCurrent();
        return store.query("SELECT id FROM baobab_import_run WHERE tenant_id=? AND actor=? AND document_type=? ORDER BY created_at DESC LIMIT 50",who.tenantId(),who.userId(),type)
            .stream().map(row->status(str(row,"id"))).toList();
    }
    public Map<String,Object> status(String id) {
        var run=owned(id); var result=new LinkedHashMap<String,Object>();
        for(String key:List.of("id","document_type","mode","state","file_name","total","error_message","created_at")) result.put(key,run.get(key));
        result.put("headers",read(str(run,"headers_json"),new TypeReference<List<String>>(){}));
        result.put("mapping",read(str(run,"mapping_json"),new TypeReference<Map<String,String>>(){}));
        result.put("clear",read(str(run,"clear_json"),new TypeReference<List<String>>(){}));
        result.put("counts",store.query("SELECT state,COUNT(*) AS count FROM baobab_import_row WHERE run_id=? GROUP BY state",id));
        return result;
    }
    public List<Map<String,Object>> rows(String id, int offset) {
        var run=owned(id); String type=str(run,"document_type");
        var rows=store.query("SELECT row_number,source_json,state,error_message,result_name,target_id FROM baobab_import_row WHERE run_id=? ORDER BY row_number LIMIT 50 OFFSET ?",id,Math.max(0,offset));
        for(var row:rows) {
            // Source values were supplied by this user, not read from business records. Never expose stored plans.
            row.put("cells",read(str(row,"source_json"),new TypeReference<List<String>>(){})); row.remove("source_json");
            String target=str(row,"target_id");
            if (target!=null && writer.find(type,target).isEmpty()) { row.remove("target_id"); row.remove("result_name"); }
        }
        return rows;
    }
    public void check(String id, Map<String,String> mapping, Set<String> clear) {
        owned(id);
        store.locked(id,run->{
            if (!Set.of("Draft","Ready").contains(str(run,"state"))) throw bad("Only an editable import can be checked");
            String type=str(run,"document_type"),mode=str(run,"mode"); authorize(type,mode);
            var headers=read(str(run,"headers_json"),new TypeReference<List<String>>(){});
            if (!mapping.keySet().equals(new HashSet<>(headers))) throw bad("Map or explicitly ignore every source column");
            var allowed=new HashSet<>(eligible(type).stream().map(BFieldDefinition::fieldname).toList());
            if (mode.equals("Update")) allowed.add("_target");
            var destinations=new HashSet<String>();
            for (String value:mapping.values()) {
                if (value==null) throw bad("Choose a field or Ignore for each column");
                if (!value.isEmpty() && (!allowed.contains(value) || !destinations.add(value))) throw bad("Unsupported or repeated destination: " + value);
            }
            if (destinations.isEmpty() || (mode.equals("Update") && !destinations.contains("_target"))) throw bad("Choose fields and an update target column");
            if (!destinations.containsAll(clear) || clear.contains("_target")) throw bad("Clear-empty fields must be mapped writable fields");
            store.jdbc.update("UPDATE baobab_import_run SET mapping_json=?,clear_json=?,schema_hash=?,state='Checking',error_message=NULL WHERE id=?",json(mapping),json(clear),hash(type),id);
            store.jdbc.update("UPDATE baobab_import_row SET plan_json=NULL,state='Unchecked',error_message=NULL,target_id=NULL,result_name=NULL WHERE run_id=?",id);
            return null;
        });
    }
    public void start(String id) {
        owned(id); store.locked(id,run->{
            String state=str(run,"state");
            if (Set.of("Running","Completed","CompletedWithErrors").contains(state)) return null;
            if (!state.equals("Ready")) throw bad("Check the import successfully before starting");
            authorize(str(run,"document_type"),str(run,"mode")); requireSchema(run);
            store.state(id,"Running",null); return null;
        });
    }
    public void cancel(String id) { owned(id); store.locked(id,r->{ if(ACTIVE.contains(str(r,"state"))) store.state(id,"Cancelled",null); return null; }); }
    public void resume(String id) {
        owned(id); store.locked(id,r->{
            if (!Set.of("Cancelled","Failed").contains(str(r,"state"))) throw bad("Only cancelled or stopped imports can resume");
            requireSchema(r); authorize(str(r,"document_type"),str(r,"mode"));
            if(store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND state='Planned'",Integer.class,id)==0) throw bad("No checked rows remain to resume");
            store.state(id,"Running",null); return null;
        });
    }
    public List<String> due() { return store.jdbc.queryForList("SELECT id FROM baobab_import_run WHERE state IN ('Uploaded','Checking','Running') ORDER BY created_at LIMIT 10",String.class); }

    /** A database run-row lock is held until both the document and its result commit. No stale worker can overlap. */
    public boolean advance(String id) {
        final int[] rowNumber={0}; final String[] phase={null};
        try {
            return Boolean.TRUE.equals(store.locked(id,run->{
                String state=str(run,"state"); phase[0]=state;
                if(!ACTIVE.contains(state)) return false;
                return asSubmitter(run,()->{
                    String type=str(run,"document_type"); authorize(type,str(run,"mode"));
                    if(state.equals("Uploaded")) { load(run); return true; }
                    requireSchema(run);
                    String pending=state.equals("Checking")?"Unchecked":"Planned";
                    var rows=store.query("SELECT * FROM baobab_import_row WHERE run_id=? AND state=? ORDER BY row_number LIMIT 1",id,pending);
                    if(rows.isEmpty()) {
                        int errors=store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND state IN ('Invalid','Error')",Integer.class,id);
                        store.state(id,state.equals("Checking") ? (errors==0 ? "Ready":"Draft") : (errors==0?"Completed":"CompletedWithErrors"),errors>0 && state.equals("Checking")?"Correct the row errors and check again":null);
                        return false;
                    }
                    var row=rows.get(0); rowNumber[0]=((Number)row.get("row_number")).intValue();
                    if(state.equals("Checking")) {
                        var plan=plan(run,row);
                        var write=plan.writes().get(0);
                        if(write.targetId()!=null && store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND target_id=? AND state='Planned'",Integer.class,id,write.targetId())>0) throw bad("Repeated update target");
                        String predicted = write.targetId() == null ? predictedName(type, write.values()) : null;
                        if (write.targetId() == null && predicted != null) {
                            if (writer.find(type, predicted).isPresent() || store.jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND result_name=? AND state='Planned'", Integer.class, id, predicted) > 0)
                                throw bad("A record with this name already exists or repeats in this file");
                        }
                        store.jdbc.update("UPDATE baobab_import_row SET state='Planned',plan_json=?,target_id=?,result_name=? WHERE run_id=? AND row_number=?",json(plan),write.targetId(),predicted,id,rowNumber[0]);
                    } else {
                        ImportPlan plan=read(str(row,"plan_json"),new TypeReference<ImportPlan>(){}); var write=plan.writes().get(0);
                        var values=new LinkedHashMap<>(write.values());
                        // Recheck mapping eligibility and links after preflight; a new policy must not silently drop a write.
                        var allowed=new HashSet<>(eligible(type).stream().map(BFieldDefinition::fieldname).toList());
                        if(!allowed.containsAll(values.keySet())) throw new BaobabPermissionDeniedException("Mapped fields are no longer writable");
                        for(var f:eligible(type)) if(f.fieldtype()==BFieldType.LINK && values.get(f.fieldname())!=null) resolveLink(f,values.get(f.fieldname()).toString());
                        if(write.targetId()!=null) {
                            var def=registry.getRequired(type);
                            store.query("SELECT id FROM "+sql.sqlDialect().tableName(def.tableName())+" WHERE id=? AND tenant_id=? FOR UPDATE",UUID.fromString(write.targetId()),str(run,"tenant_id"));
                            values.put("version",write.expectedVersion());
                        }
                        var saved=writer.write(type,write.targetId(),values,null);
                        store.jdbc.update("UPDATE baobab_import_row SET state='Success',target_id=?,result_name=?,error_message=NULL WHERE run_id=? AND row_number=?",saved.getId().toString(),saved.getName(),id,rowNumber[0]);
                    }
                    return true;
                });
            }));
        } catch (RuntimeException failure) {
            // A failed lifecycle save marks its transaction rollback-only. Record the outcome in a fresh transaction.
            return Boolean.TRUE.equals(store.locked(id,run->{
                if(!Objects.equals(phase[0],str(run,"state"))) return false;
                if(failure instanceof BaobabPermissionDeniedException || rowNumber[0]==0 || !(failure instanceof BaobabValidationException || failure instanceof BaobabConflictException || failure instanceof BaobabNotFoundException || integrityFailure(failure))) {
                    LOG.error("Import {} stopped at source row {}", id, rowNumber[0], failure);
                    store.state(id,"Failed",safe(failure)); return false;
                }
                store.jdbc.update("UPDATE baobab_import_row SET state=?,error_message=? WHERE run_id=? AND row_number=? AND state=?",phase[0].equals("Checking")?"Invalid":"Error",safe(failure),id,rowNumber[0],phase[0].equals("Checking")?"Unchecked":"Planned");
                return true;
            }));
        }
    }
    private void load(Map<String,Object> run) {
        try(var input=files.loadContent(UUID.fromString(str(run,"file_id"))).getInputStream()) {
            var sheet=reader.read(input,str(run,"file_name"),str(run,"sheet"),str(run,"delimiter"));
            var mapping=new LinkedHashMap<String,String>(); var fields=eligible(str(run,"document_type"));
            for(String header:sheet.headers()) {
                String target=fields.stream().filter(f->header.equalsIgnoreCase(f.fieldname()) || header.equalsIgnoreCase(f.label())).map(BFieldDefinition::fieldname).findFirst().orElse("");
                if(str(run,"mode").equals("Update") && Set.of("name","id","_target").contains(header.toLowerCase(Locale.ROOT))) target="_target";
                mapping.put(header,target);
            }
            String id=str(run,"id");
            for(var row:sheet.rows()) store.jdbc.update("INSERT INTO baobab_import_row (run_id,row_number,source_json,state) VALUES (?,?,?,'Unchecked')",id,row.number(),json(row.cells()));
            store.jdbc.update("UPDATE baobab_import_run SET state='Draft',total=?,headers_json=?,mapping_json=? WHERE id=?",sheet.rows().size(),json(sheet.headers()),json(mapping),id);
        } catch(BaobabValidationException e) { throw e; }
        catch(Exception e) { throw bad("Could not read the file. Check its format and worksheet selection."); }
    }
    private ImportPlan plan(Map<String,Object> run, Map<String,Object> row) {
        String type=str(run,"document_type"),mode=str(run,"mode");
        var mapping=read(str(run,"mapping_json"),new TypeReference<Map<String,String>>(){});
        var headers=read(str(run,"headers_json"),new TypeReference<List<String>>(){});
        var cells=read(str(row,"source_json"),new TypeReference<List<String>>(){});
        var clear=new HashSet<>(read(str(run,"clear_json"),new TypeReference<List<String>>(){}));
        var fields=eligible(type); var byName=new HashMap<String,BFieldDefinition>(); fields.forEach(f->byName.put(f.fieldname(),f));
        var values=new LinkedHashMap<String,Object>(); String key=null;
        for(int i=0;i<headers.size();i++) {
            String field=mapping.get(headers.get(i)),text=cells.get(i);
            if(field==null || field.isEmpty()) continue;
            if(field.equals("_target")) { key=text.trim(); continue; }
            if(!byName.containsKey(field)) throw new BaobabPermissionDeniedException("Mapped field is no longer writable");
            if(text.isBlank()) { if(mode.equals("Update") && clear.contains(field)) values.put(field,null); continue; }
            values.put(field,convert(byName.get(field),text));
        }
        BaobabDocument target=null;
        if(mode.equals("Update")) {
            if(key==null || key.isBlank()) throw bad("Record name or ID is required");
            target=writer.find(type,key).orElseThrow(()->bad("Update target was not found or is not accessible"));
        }
        for(var f:fields) if(f.required() && (values.containsKey(f.fieldname()) ? values.get(f.fieldname())==null : mode.equals("Insert") && f.defaultValue()==null)) throw bad(f.label()+" is required");
        return new ImportPlan(1,List.of(new ImportPlan.RecordWrite(type,target==null?null:target.getId().toString(),target==null?null:(target.getVersion()==null?0L:target.getVersion()),values)));
    }
    private String predictedName(String type, Map<String,Object> values) {
        String naming=registry.getRequired(type).autoname();
        if(naming==null || !naming.startsWith("field:")) return null;
        Object value=values.get(naming.substring(6));return value==null?null:value.toString();
    }
    private static boolean integrityFailure(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())
            if(cause instanceof org.springframework.dao.DataIntegrityViolationException) return true;
        return false;
    }
    private Object convert(BFieldDefinition f,String text) {
        try {
            return switch(f.fieldtype()) {
                case INT -> Long.valueOf(text.trim());
                case FLOAT,CURRENCY -> new BigDecimal(text.trim());
                case BOOLEAN,CHECK -> switch(text.trim().toLowerCase(Locale.ROOT)) { case "true","yes","1" -> true; case "false","no","0" -> false; default -> throw new IllegalArgumentException(); };
                case DATE -> LocalDate.parse(text.trim()).toString();
                case DATETIME -> OffsetDateTime.parse(text.trim()).toString();
                case LINK -> resolveLink(f,text.trim());
                case SELECT -> { if(f.options()!=null && !f.options().isBlank() && Arrays.stream(f.options().split("\\R")).noneMatch(v->v.trim().equals(text))) throw new IllegalArgumentException(); yield text; }
                case TABLE -> throw new IllegalArgumentException();
                default -> text;
            };
        } catch(BaobabPermissionDeniedException e) { throw e; }
        catch(RuntimeException e) { throw bad("Invalid value for "+f.label()); }
    }
    private String resolveLink(BFieldDefinition field,String key) {
        writer.require(field.options(),"READ");
        return writer.find(field.options(),key).orElseThrow(()->bad(field.label()+": linked record was not found or is not accessible")).getId().toString();
    }
    private List<BFieldDefinition> eligible(String type) {
        var hidden=new HashSet<>(policies.hiddenFields(type)); hidden.addAll(policies.protectedFields(type));
        var probe=new HashMap<String,Object>(); registry.getRequired(type).fields().forEach(f->probe.put(f.fieldname(),"import-probe"));
        var seen=new HashMap<>(probe);
        try { policies.beforeResponse(type,seen); } catch(RuntimeException ignored) { /* Record-specific policies must declare hidden/protected fields too. */ }
        probe.forEach((key,value)->{if(!Objects.equals(value,seen.get(key))) hidden.add(key);});
        authoring.find(type).ifPresent(a->unsupported(a.vantSchema(),hidden));
        return registry.getRequired(type).fields().stream().filter(f->f.fieldtype()!=BFieldType.TABLE && f.storage()!=FieldStorage.SYSTEM && !SYSTEM.contains(f.fieldname()) && !hidden.contains(f.fieldname())).toList();
    }
    private void unsupported(com.fasterxml.jackson.databind.JsonNode node,Set<String> hidden) {
        if(node==null) return;
        if(node.isObject()) {
            String kind=node.path("fieldtype").asText("").toLowerCase(Locale.ROOT);
            if(kind.startsWith("attach") || Set.of("signature","password","html","button","table").contains(kind) || node.path("read_only").asBoolean(false) || node.path("readOnly").asBoolean(false)) hidden.add(node.path("fieldname").asText());
        }
        if(node.isContainerNode()) node.forEach(child->unsupported(child,hidden));
    }
    private void authorize(String type,String mode) {
        if(!Set.of("Insert","Update").contains(mode)) throw bad("Choose Insert or Update");
        var def=registry.getRequired(type);
        boolean child=authoring.find(type).map(a->a.vantSchema().path("is_child_table").asBoolean(false)).orElse(false) || registry.listAll().stream().flatMap(d->d.fields().stream()).anyMatch(f->f.fieldtype()==BFieldType.TABLE && type.equals(f.options()));
        if(def.coreDocument() || def.virtualDocument() || !def.tenantScoped() || def.userCannotCreate() || child) throw bad("Imports support writable main application documents only");
        writer.require(type,"READ"); writer.require(type,mode.equals("Insert")?"CREATE":"WRITE");
    }
    private Map<String,Object> owned(String id) {
        var run=store.run(id); var who=TenantContext.requireCurrent();
        if(run==null || !who.tenantId().equals(str(run,"tenant_id")) || !who.userId().equals(str(run,"actor"))) throw new BaobabNotFoundException("Import",id);
        writer.require(str(run,"document_type"),"READ"); return run;
    }
    private <T>T asSubmitter(Map<String,Object> run,Supplier<T> work) {
        var previous=BaobabSecurityContextHolder.current().orElse(null);
        try {
            var snapshot=security.resolveFreshSnapshot(str(run,"tenant_id"),str(run,"actor"));
            if(!BaobabSecurityService.isActiveUser(snapshot)) throw new BaobabPermissionDeniedException("Submitting user is no longer active");
            BaobabSecurityContextHolder.set(snapshot);
            return TenantContext.callAs(new TenantExecution(snapshot.tenantId(),snapshot.currentUser().actor(),Set.copyOf(snapshot.roles()),false),work);
        } finally { if(previous==null) BaobabSecurityContextHolder.clear(); else BaobabSecurityContextHolder.set(previous); }
    }
    private String hash(String type) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((json(registry.getRequired(type))+authoring.find(type).map(a->a.vantSchema().toString()).orElse("")).getBytes(StandardCharsets.UTF_8))); }
        catch(Exception e) { throw new IllegalStateException(e); }
    }
    private void requireSchema(Map<String,Object> run) { if(!Objects.equals(str(run,"schema_hash"),hash(str(run,"document_type")))) throw bad("Document schema changed. Create and check a new import."); }
    public String json(Object value) { try { return mapper.writeValueAsString(value); } catch(Exception e) { throw new IllegalStateException(e); } }
    private <T>T read(String text,TypeReference<T> type) { try {return mapper.readValue(text,type);}catch(Exception e){throw new IllegalStateException(e);} }
    private static String str(Map<String,Object> map,String key) { var value=map.get(key);return value==null?null:value.toString(); }
    private static String safe(RuntimeException failure) {
        if (integrityFailure(failure)) return "Record could not be saved. Check required values and duplicate names.";
        String message=(failure instanceof BaobabValidationException || failure instanceof BaobabConflictException || failure instanceof BaobabNotFoundException || failure instanceof BaobabPermissionDeniedException) ? failure.getMessage() : "Import stopped because of a server error. Contact an administrator.";
        return message==null?"Import failed":message.substring(0,Math.min(message.length(),500));
    }
    private static BaobabValidationException bad(String message) {return new BaobabValidationException(message);}
}
