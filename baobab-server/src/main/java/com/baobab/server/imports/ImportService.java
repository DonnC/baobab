package com.baobab.server.imports;

import com.baobab.core.utils.BaobabDurations;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.*;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.importing.*;
import com.baobab.core.job.JobManager;
import com.baobab.core.metadata.*;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.*;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.utils.BaobabFieldValues;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.RecordTitle;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.files.*;
import java.net.URLEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

@Service
public class ImportService {
    private static final Logger LOG = LoggerFactory.getLogger(ImportService.class);
    static final int MAX_UNSTARTED = 10;
    private static final Set<String> SYSTEM = Set.of("id","name","tenant_id","owner","created_by","created_at","modified_by","modified_at","docstatus","version","parent_id","parenttype","parentfield","idx");
    private static final Set<String> ACTIVE = Set.of("Uploaded","Checking","Running");
    private final ImportStore store;
    private final BaobabReadableRecords readableRecords;
    private final JobManager jobs;
    private final BaobabJsonUtils json;
    private final ImportFileReader reader;
    private final BResourceRegistry registry;
    private final AuthorizedDocumentWriter writer;
    private final BaobabFieldPolicies policies;
    private final BaobabSecurityService security;
    private final BaobabFileService files;
    private final BaobabListQueryPlanner sql;
    private final BaobabDocumentAuthoringService authoring;

    public ImportService(BaobabReadableRecords readableRecords, ImportStore store, BaobabJsonUtils json, ImportFileReader reader, BResourceRegistry registry,
            AuthorizedDocumentWriter writer, BaobabFieldPolicies policies, BaobabSecurityService security,
            BaobabFileService files, BaobabListQueryPlanner sql, BaobabDocumentAuthoringService authoring, JobManager jobs) {
        this.readableRecords = readableRecords; this.jobs = jobs; this.store=store; this.json=json; this.reader=reader; this.registry=registry; this.writer=writer;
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
    /** Three illustrative rows, using readable existing targets for updates and links where available. */
    public List<List<String>> template(String type, String mode) {
        var columns = fields(type, mode);
        var examples = "Update".equals(mode) ? writer.examples(type, 3) : List.<Map<String,Object>>of();
        var links = new HashMap<String, List<Map<String,Object>>>();
        var rows = new ArrayList<List<String>>();
        rows.add(columns.stream().map(field -> String.valueOf(field.get("fieldname"))).toList());
        for (int index = 0; index < 3; index++) {
            var row = new ArrayList<String>();
            var existing = index < examples.size() ? examples.get(index) : Map.<String,Object>of();
            for (var field : columns) {
                String key = String.valueOf(field.get("fieldname"));
                if (key.equals("_target")) {
                    row.add(String.valueOf(existing.getOrDefault("name", "EXISTING_RECORD_" + (index + 1))));
                    continue;
                }
                if (existing.containsKey(key)) {
                    row.add(existing.get(key) == null ? "" : existing.get(key).toString());
                    continue;
                }
                Object fallback = field.get("default");
                if (fallback != null) { row.add(fallback.toString()); continue; }
                String label = String.valueOf(field.get("label"));
                String value = switch (String.valueOf(field.get("fieldtype"))) {
                    case "int" -> String.valueOf(index + 1);
                    case "float", "currency" -> (index + 1) + ".00";
                    case "boolean", "check" -> "true";
                    case "date" -> LocalDate.now().plusDays(index).toString();
                    case "datetime" -> LocalDate.now().plusDays(index).atStartOfDay().atOffset(ZoneOffset.UTC).toString();
                    case "select" -> Optional.ofNullable(field.get("options")).map(Object::toString)
                            .filter(options -> !options.isBlank()).map(options -> options.split("\\R")[0].trim()).orElse("");
                    case "link" -> {
                        String target = String.valueOf(field.get("options"));
                        var choices = links.computeIfAbsent(target, ignored -> {
                            if (!security.hasDocumentPermission(target, "READ")) return List.of();
                            return writer.examples(target, 3);
                        });
                        yield choices.isEmpty() ? "" : String.valueOf(choices.get(index % choices.size()).getOrDefault("name", ""));
                    }
                    default -> "Example " + label + " " + (index + 1);
                };
                row.add(value);
            }
            rows.add(row);
        }
        return rows;
    }

    @Transactional
    public Map<String,Object> create(String type, String mode, MultipartFile file) {
        authorize(type,mode);
        if (file.getSize()<=0 || file.getSize()>ImportFileReader.MAX_BYTES) throw bad("Choose a non-empty file up to 5 MiB");
        String name=Optional.ofNullable(file.getOriginalFilename()).orElse("");
        if (name.length()>255 || !name.toLowerCase(Locale.ROOT).matches(".*\\.(csv|xlsx)")) throw bad("Choose a CSV or XLSX file");
        var execution=TenantContext.requireCurrent();
        if (execution.systemMode()) throw bad("An import needs a submitting user");
        // Provider identities without persisted membership cannot be safely reauthorized by the worker.
        var identity=security.resolveFreshSnapshot(execution.tenantId(),execution.userId());
        if (!BaobabSecurityService.isActiveUser(identity)) throw bad("Background imports require an active persisted user membership");
        // One person keeps at most a few imports that have not started; unstarted ones are removed after a week.
        Integer waiting=store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_run WHERE tenant_id=? AND actor=? AND state IN ('Uploaded','Draft','Ready')",
                Integer.class,execution.tenantId(),execution.userId());
        if (waiting!=null && waiting>=MAX_UNSTARTED) throw bad("You have "+MAX_UNSTARTED+" imports that have not started. Start or cancel one first.");
        String id=UUID.randomUUID().toString();
        var media=files.uploadPrivateSource(file);
        store.jdbc.update("INSERT INTO baobab_import_run (id,tenant_id,actor,document_type,mode,state,file_id,file_name,sheet,delimiter,headers_json,mapping_json,clear_json,total,created_at) VALUES (?,?,?,?,?,'Uploaded',?,?,?,?,?,'{}','[]',0,?)",
            id,execution.tenantId(),execution.userId(),type,mode,media.fileId(),name,null,",","[]",System.currentTimeMillis());
        enqueue(id, "Uploaded");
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
        result.put("job_name", security.hasDocumentPermission("BackgroundJob", "READ") ? run.get("job_name") : null);
        result.put("headers",read(str(run,"headers_json"),new TypeReference<List<String>>(){}));
        result.put("mapping",read(str(run,"mapping_json"),new TypeReference<Map<String,String>>(){}));
        result.put("clear",read(str(run,"clear_json"),new TypeReference<List<String>>(){}));
        result.put("counts",store.query("SELECT state,COUNT(*) AS count FROM baobab_import_row WHERE run_id=? GROUP BY state",id));
        return result;
    }
    public List<Map<String,Object>> rows(String id, int offset) { return rows(id, offset, 50); }
    public List<Map<String,Object>> rows(String id, int offset, int limit) {
        var run=owned(id); String type=str(run,"document_type");
        var rows=store.query("SELECT row_number,source_json,state,error_message,result_name,target_id FROM baobab_import_row WHERE run_id=? ORDER BY row_number LIMIT ? OFFSET ?",id,Math.max(1,Math.min(50,limit)),Math.max(0,offset));
        for(var row:rows) {
            // Source values were supplied by this user, not read from business records. Never expose stored plans.
            row.put("cells",read(str(row,"source_json"),new TypeReference<List<String>>(){})); row.remove("source_json");
            String target=str(row,"target_id");
            if (target!=null && writer.find(type,target).isEmpty()) { row.remove("target_id"); row.remove("result_name"); }
        }
        return rows;
    }
    /** Small display cells; full original values are retained for execution and error downloads. */
    public List<Map<String,Object>> rowViews(String id, int offset, int limit) {
        var rows = rows(id, offset, limit);
        for (var row : rows) {
            @SuppressWarnings("unchecked") var cells = (List<String>) row.get("cells");
            row.put("truncated", cells.stream().anyMatch(cell -> cell.length() > 512));
            row.put("cells", cells.stream().map(cell -> cell.length() > 512 ? cell.substring(0,512) + "…" : cell).toList());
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
            enqueue(id, "Checking");
            return null;
        });
    }
    public void start(String id) {
        owned(id); store.locked(id,run->{
            String state=str(run,"state");
            if (Set.of("Running","Completed","CompletedWithErrors").contains(state)) return null;
            if (!state.equals("Ready")) throw bad("Check the import successfully before starting");
            authorize(str(run,"document_type"),str(run,"mode")); requireSchema(run);
            store.state(id,"Running",null); enqueue(id, "Running"); return null;
        });
    }
    public void cancel(String id) { owned(id); store.locked(id,r->{ if(ACTIVE.contains(str(r,"state"))) store.state(id,"Cancelled",null); return null; }); }
    public void resume(String id) {
        owned(id); store.locked(id,r->{
            if (!Set.of("Cancelled","Failed").contains(str(r,"state"))) throw bad("Only cancelled or stopped imports can resume");
            requireSchema(r); authorize(str(r,"document_type"),str(r,"mode"));
            if(store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND state='Planned'",Integer.class,id)==0) throw bad("No checked rows remain to resume");
            store.state(id,"Running",null); enqueue(id, "Running"); return null;
        });
    }
    private void enqueue(String id, String phase) {
        String job = jobs.enqueue("documentImports", "process", Map.of("importId", id, "phase", phase));
        store.jdbc.update("UPDATE baobab_import_run SET job_name=? WHERE id=?", job, id);
    }
    public record WorkState(String phase, int total, int processed, String error, String documentType, String actor) {}
    public WorkState workState(String id, String phase) {
        var run = store.run(id);
        if (run == null) throw bad("Import no longer exists");
        String rowCondition = phase.equals("Checking") ? "state<>'Unchecked'" : "state IN ('Success','Error')";
        int processed = store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND " + rowCondition, Integer.class, id);
        return new WorkState(str(run,"state"), ((Number)run.get("total")).intValue(), processed, str(run,"error_message"), str(run,"document_type"), str(run,"actor"));
    }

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
                        if(state.equals("Running")) notifyFinished(run, errors==0 ? "finished" : "finished with errors", errors);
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
                        store.jdbc.update("UPDATE baobab_import_row SET state='Planned',plan_json=?,target_id=?,result_name=?,title_key=? WHERE run_id=? AND row_number=?",json(plan),write.targetId(),predicted,
                                titleKey(RecordTitle.of(registry.getRequired(type),write.values())),id,rowNumber[0]);
                    } else {
                        ImportPlan plan=read(str(row,"plan_json"),new TypeReference<ImportPlan>(){}); var write=plan.writes().get(0);
                        var values=new LinkedHashMap<>(write.values());
                        // Recheck mapping eligibility and links after preflight; a new policy must not silently drop a write.
                        var allowed=new HashSet<>(eligible(type).stream().map(BFieldDefinition::fieldname).toList());
                        if(!allowed.containsAll(values.keySet())) throw new BaobabPermissionDeniedException("Mapped fields are no longer writable");
                        for(var f:eligible(type)) if(f.fieldtype()==BFieldType.LINK && values.get(f.fieldname())!=null) values.put(f.fieldname(),resolveLink(f,values.get(f.fieldname()).toString()));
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
                if(failure instanceof BaobabPermissionDeniedException || rowNumber[0]==0 || !(failure instanceof BaobabException refusal && refusal.getStatusCode()<500 || integrityFailure(failure))) {
                    LOG.error("Import {} stopped at source row {}", id, rowNumber[0], failure);
                    store.state(id,"Failed",safe(failure));
                    if("Running".equals(phase[0])) TenantContext.runAs(TenantContext.system(str(run,"tenant_id")), () -> notifyFinished(run, "stopped", -1));
                    return false;
                }
                store.jdbc.update("UPDATE baobab_import_row SET state=?,error_message=? WHERE run_id=? AND row_number=? AND state=?",phase[0].equals("Checking")?"Invalid":"Error",safe(failure),id,rowNumber[0],phase[0].equals("Checking")?"Unchecked":"Planned");
                return true;
            }));
        }
    }
    private void load(Map<String,Object> run) {
        try(var input=files.loadContent(UUID.fromString(str(run,"file_id"))).getInputStream()) {
            var batch = new ArrayList<ImportFileReader.SourceRow>(100);
            int[] characters = {0};
            var sheet=reader.stream(input,str(run,"file_name"), row -> {
                int size = row.cells().stream().mapToInt(String::length).sum();
                if (!batch.isEmpty() && (batch.size() >= 100 || characters[0] + size > 512 * 1024)) {
                    stage(str(run,"id"), batch); batch.clear(); characters[0] = 0;
                }
                batch.add(row); characters[0] += size;
            });
            if (!batch.isEmpty()) stage(str(run,"id"), batch);
            var mapping=new LinkedHashMap<String,String>(); var fields=eligible(str(run,"document_type"));
            for(String header:sheet.headers()) {
                String target=fields.stream().filter(f->header.equalsIgnoreCase(f.fieldname()) || header.equalsIgnoreCase(f.label())).map(BFieldDefinition::fieldname).findFirst().orElse("");
                if(str(run,"mode").equals("Update") && Set.of("name","id","_target").contains(header.toLowerCase(Locale.ROOT))) target="_target";
                mapping.put(header,target);
            }
            String id=str(run,"id");
            store.jdbc.update("UPDATE baobab_import_run SET state='Draft',total=?,headers_json=?,mapping_json=? WHERE id=?",sheet.rows(),json(sheet.headers()),json(mapping),id);
        } catch(BaobabValidationException e) { throw e; }
        catch(Exception e) { throw bad("Could not read the file. Use a comma-separated CSV or an XLSX workbook with data on its first sheet."); }
    }
    private void stage(String id, List<ImportFileReader.SourceRow> rows) {
        store.jdbc.batchUpdate("INSERT INTO baobab_import_row (run_id,row_number,source_json,state) VALUES (?,?,?,'Unchecked')",
                rows.stream().map(row -> new Object[]{id, row.number(), json(row.cells())}).toList());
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
            var definition=byName.get(field);
            if(definition.fieldtype()==BFieldType.LINK) {
                // By id, name or title; or a record an earlier row of this file makes, which is looked up again when written.
                String linked=findLink(definition,text.trim());
                if(linked==null && !madeEarlierInFile(str(run,"id"),((Number)row.get("row_number")).intValue(),definition,text.trim(),type))
                    throw bad(definition.label()+": linked record was not found or is not accessible");
                values.put(field,linked==null?text.trim():linked);
                continue;
            }
            values.put(field,convert(definition,text));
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
            if(cause instanceof DataIntegrityViolationException) return true;
        return false;
    }
    private Object convert(BFieldDefinition f,String text) {
        try {
            return switch(f.fieldtype()) {
                case INT -> Long.valueOf(text.trim());
                case FLOAT,CURRENCY,PERCENT -> new BigDecimal(text.trim().replace("%", ""));
                case DURATION -> BaobabDurations.parse(text).orElseThrow(() -> bad("Invalid length of time for " + f.label() + "; write it like 1h 30m"));
                case BOOLEAN,CHECK -> switch(text.trim().toLowerCase(Locale.ROOT)) { case "true","yes","1" -> true; case "false","no","0" -> false; default -> throw bad("Invalid value for " + f.label()); };
                case DATE -> LocalDate.parse(text.trim()).toString();
                case DATETIME -> OffsetDateTime.parse(text.trim()).toString();
                case LINK -> resolveLink(f,text.trim());
                case MULTISELECT -> { List<String> values = BaobabFieldValues.stringList(text); List<String> allowed = BaobabFieldValues.optionValues(f.options()); if(!allowed.isEmpty() && !allowed.containsAll(values)) throw bad("Invalid value for " + f.label()); yield values; }
                case SELECT -> { if(f.options()!=null && !f.options().isBlank() && !BaobabFieldValues.optionValues(f.options()).contains(text)) throw bad("Invalid value for " + f.label()); yield text; }
                case TABLE -> throw bad("Invalid value for " + f.label());
                default -> text;
            };
        } catch(BaobabPermissionDeniedException e) { throw e; }
        catch(RuntimeException e) { throw bad("Invalid value for "+f.label()); }
    }
    private String resolveLink(BFieldDefinition field,String key) {
        String found=findLink(field,key);
        if(found==null) throw bad(field.label()+": linked record was not found or is not accessible");
        return found;
    }
    /**
     * A linked record by its id or name, else by what people call it (its naming or title field) when exactly one
     * readable record has that title. Null when none or several match.
     */
    private String findLink(BFieldDefinition field,String key) {
        writer.require(field.options(),"READ");
        var direct=writer.find(field.options(),key);
        if(direct.isPresent()) return direct.get().getId().toString();
        var target=registry.getRequired(field.options());
        var readable=readableRecords.of(field.options());
        for(String title:RecordTitle.titleFields(target)) {
            if(readable.hiddenFields().contains(title)) continue;
            var ids=readable.idsWhere(List.of(new FilterCriterion(title,SqlFilterOperator.EQ,key)),2);
            if(ids.size()==1) return ids.get(0).toString();
            if(ids.size()>1) throw bad(field.label()+": more than one "+target.resourceName()+" is called "+key+"; use its ID");
        }
        return null;
    }
    /** Whether an earlier row of this import creates the record a link names (a parent above its children in a tree file). */
    private boolean madeEarlierInFile(String runId,int rowNumber,BFieldDefinition field,String key,String type) {
        if(!type.equals(field.options())) return false;
        return store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND row_number<? AND state='Planned' AND (result_name=? OR title_key=?)",
                Integer.class,runId,rowNumber,key,titleKey(key))>0;
    }
    private static String titleKey(String title) {
        if(title==null || title.isBlank()) return null;
        String key=title.trim().toLowerCase(Locale.ROOT);
        return key.length()>255?key.substring(0,255):key;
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
    private void unsupported(JsonNode node,Set<String> hidden) {
        if(node==null) return;
        if(node.isObject()) {
            String kind=node.path("fieldtype").asString("").toLowerCase(Locale.ROOT);
            if(kind.startsWith("attach") || Set.of("signature","password","html","button","table").contains(kind) || node.path("read_only").asBoolean(false) || node.path("readOnly").asBoolean(false)) hidden.add(node.path("fieldname").asString(""));
        }
        if(node.isContainer()) node.forEach(child->unsupported(child,hidden));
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
    private ObjectProvider<BaobabNotifications> notifications;

    @Autowired
    void setNotifications(ObjectProvider<BaobabNotifications> notifications) {
        this.notifications = notifications;
    }

    /** Tells the person who started an import that it is done, linking to its progress page. */
    private void notifyFinished(Map<String,Object> run, String outcome, int errors) {
        var sender = notifications == null ? null : notifications.getIfAvailable();
        String actor = str(run,"actor");
        if (sender == null || actor == null || !actor.contains("@")) return;
        try {
            String id = str(run,"id"), type = str(run,"document_type");
            int total = ((Number) run.getOrDefault("total", 0)).intValue();
            int imported = store.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_import_row WHERE run_id=? AND state='Success'", Integer.class, id);
            sender.notify(SystemEvents.IMPORT_FINISHED)
                    .to(Recipient.user(actor))
                    .link(DeskLinks.page("imports/" + type) + "?run=" + URLEncoder.encode(id, StandardCharsets.UTF_8))
                    .data("document_type", type).data("outcome", outcome).data("total", total).data("imported", imported)
                    .data("errors", errors < 0 ? "Stopped" : String.valueOf(errors))
                    .source("system").key("import-finished:" + id)
                    .send();
        } catch (RuntimeException notifying) {
            LOG.warn("Could not notify {} about import {}: {}", actor, str(run,"id"), notifying.getMessage());
        }
    }

    private <T>T asSubmitter(Map<String,Object> run,Supplier<T> work) {
        return security.callAsUser(str(run,"tenant_id"),str(run,"actor"),work);
    }
    private String hash(String type) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((json(registry.getRequired(type))+authoring.find(type).map(a->a.vantSchema().toString()).orElse("")).getBytes(StandardCharsets.UTF_8))); }
        catch(Exception e) { throw new BaobabConfigurationException("Could not fingerprint the import schema", e); }
    }
    private void requireSchema(Map<String,Object> run) { if(!Objects.equals(str(run,"schema_hash"),hash(str(run,"document_type")))) throw bad("Document schema changed. Create and check a new import."); }
    public String json(Object value) { return json.writeSnapshot(value); }
    private <T>T read(String text,TypeReference<T> type) { return json.readSnapshot(text,type); }
    private static String str(Map<String,Object> map,String key) { var value=map.get(key);return value==null?null:value.toString(); }
    private static String safe(RuntimeException failure) {
        if (integrityFailure(failure)) return "Record could not be saved. Check required values and duplicate names.";
        String message=failure instanceof BaobabException refusal && refusal.getStatusCode()<500 ? failure.getMessage() : "Import stopped because of a server error. Contact an administrator.";
        return message==null?"Import failed":message.substring(0,Math.min(message.length(),500));
    }
    private static BaobabValidationException bad(String message) {return new BaobabValidationException(message);}
}
