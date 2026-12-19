package com.baobab.server.imports;

import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequestMapping("/api/imports")
@PreAuthorize("isAuthenticated()")
public class ImportController {
    private final ImportService imports;
    public ImportController(ImportService imports) {this.imports=imports;}
    public record Mapping(Map<String,String> mapping,Set<String> clear) {}
    @GetMapping("/fields") public Object fields(@RequestParam String document,@RequestParam(defaultValue="Insert") String mode) {return imports.fields(document,mode);}
    @GetMapping("/template") public ResponseEntity<byte[]> template(@RequestParam String document,@RequestParam(defaultValue="Insert") String mode) {
        String csv=imports.template(document,mode).stream().map(row -> row.stream().map(ImportController::quote)
                .collect(java.util.stream.Collectors.joining(","))).collect(java.util.stream.Collectors.joining("\r\n")) + "\r\n";
        return download(csv,document+"-template.csv");
    }
    @GetMapping public Object list(@RequestParam String document) {return imports.list(document);}
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> create(@RequestParam String document,@RequestParam(defaultValue="Insert") String mode,
            @RequestParam MultipartFile file) {
        return ResponseEntity.accepted().body(imports.create(document,mode,file));
    }
    @GetMapping("/{id}") public Object status(@PathVariable String id) {return imports.status(id);}
    @GetMapping("/{id}/rows") public Object rows(@PathVariable String id,@RequestParam(defaultValue="0") int offset, @RequestParam(defaultValue="50") int limit) {return imports.rowViews(id,offset,limit);}
    @PostMapping("/{id}/check") public ResponseEntity<?> check(@PathVariable String id,@RequestBody Mapping body) {
        imports.check(id,body.mapping()==null?Map.of():body.mapping(),body.clear()==null?Set.of():body.clear());return accepted(id);
    }
    @PostMapping("/{id}/start") public ResponseEntity<?> start(@PathVariable String id) {imports.start(id);return accepted(id);}
    @PostMapping("/{id}/cancel") public Object cancel(@PathVariable String id) {imports.cancel(id);return imports.status(id);}
    @PostMapping("/{id}/resume") public ResponseEntity<?> resume(@PathVariable String id) {imports.resume(id);return accepted(id);}
    @GetMapping("/{id}/errors") public ResponseEntity<byte[]> errors(@PathVariable String id) {
        var run=imports.status(id); @SuppressWarnings("unchecked") var headers=(List<String>)run.get("headers");
        var csv=new StringBuilder("source_row,error,");csv.append(headers.stream().map(ImportController::quote).collect(java.util.stream.Collectors.joining(","))).append("\r\n");
        boolean reported = false;
        for(int offset=0;;offset+=50) {
            var page=imports.rows(id,offset); if(page.isEmpty()) break;
            for(var row:page) if(Set.of("Invalid","Error").contains(String.valueOf(row.get("state")))) {
                reported = true;
                csv.append(quote(row.get("row_number"))).append(',').append(quote(row.get("error_message")));
                for(Object cell:(List<?>)row.get("cells")) csv.append(',').append(quote(cell));csv.append("\r\n");
            }
        }
        if (!reported && run.get("error_message") != null) {
            csv.append(quote("")).append(',').append(quote(run.get("error_message")));
            for (String ignored : headers) csv.append(',').append(quote(""));
            csv.append("\r\n");
        }
        return download(csv.toString(),"import-errors.csv");
    }
    private ResponseEntity<?> accepted(String id) {return ResponseEntity.accepted().body(imports.status(id));}
    private static ResponseEntity<byte[]> download(String csv,String name) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(name).build().toString()).body(csv.getBytes(StandardCharsets.UTF_8));
    }
    static String quote(Object value) {
        String text=value==null?"":value.toString();
        if(!text.isEmpty() && "=+-@\t\r\n".indexOf(text.stripLeading().isEmpty()?text.charAt(0):text.stripLeading().charAt(0))>=0) text="'"+text;
        return "\""+text.replace("\"","\"\"")+"\"";
    }
}
