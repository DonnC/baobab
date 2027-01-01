package com.baobab.rpa;

import com.baobab.core.automation.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** External Java worker. No Spring/Baobab host dependency and no browser dependency. One polling thread per instance. */
public final class Worker {
    private final AutomationClient client;
    private final Path spool;
    private final ObjectMapper mapper=new ObjectMapper();
    private final String incarnation=UUID.randomUUID().toString();
    private final String label;
    private final Map<String,AutomationResourceProvider> providers;
    private final Map<String,Object> sessions=new HashMap<>();
    private final Set<String> implementations;
    private long presenceAt;
    public Worker(AutomationClient client, Path spool, String label, Set<String> implementations,
            Map<String,AutomationResourceProvider> providers) throws IOException {
        this.client=client; this.spool=spool; this.label=label; this.providers=Map.copyOf(providers); this.implementations=Set.copyOf(implementations);
        Files.createDirectories(spool);
        var identity=spool.resolve(".scope");
        if (Files.exists(identity) && !Files.readString(identity).equals(client.scope()))
            throw new AutomationValidationException("FOREIGN_SPOOL","Use a separate result spool per manager and tenant");
        if (!Files.exists(identity)) Files.writeString(identity,client.scope(),StandardOpenOption.CREATE_NEW);
    }
    public boolean poll(AutomationStep handler) throws IOException {
        if (!implementations.contains(handler.implementation())) throw new AutomationValidationException("UNDECLARED_STEP","Declare every worker implementation");
        if (pending().size()>0) throw new AutomationValidationException("PENDING_RECEIPTS","Deliver pending receipts before claiming new effects");
        if (presenceAt==0 || System.nanoTime()-presenceAt>30_000_000_000L) {
            client.request("/api/automation/workers/heartbeat",Map.of("incarnation",incarnation,"label",label,"implementations",implementations));
            presenceAt=System.nanoTime();
        }
        var claim=client.request("/api/automation/claims",Map.of("implementation",handler.implementation(),"incarnation",incarnation,"leaseSeconds",300,"environment",Set.of()));
        if (claim.isEmpty()) return false;
        execute(claim,handler); return true;
    }
    @SuppressWarnings("unchecked") private void execute(Map<String,Object> claim, AutomationStep handler) throws IOException {
        String id=(String)claim.get("runId"), resource=(String)claim.get("resource");
        String providerKey=(String)claim.getOrDefault("resourceProvider",resource);
        var assignment=(Map<String,Object>)claim.get("assignment");
        String path="/api/automation/runs/" + id + "/";
        var sequence=new AtomicLong();
        var context=new AutomationStepContext((Map<String,Object>)claim.get("input"),(Map<String,Object>)claim.get("checkpoint"),
            (Map<String,Map<String,Object>>)claim.getOrDefault("outputs",Map.of()),(String)assignment.get("operationKey"),null,() -> {
                var receipt=client.request(path+"heartbeat",Map.of("assignmentId",assignment.get("id"),"incarnation",incarnation,"leaseSeconds",300));
                if (!"RUN".equals(receipt.get("control"))) throw new AutomationControlRequestedException(String.valueOf(receipt.get("control")));
            }, checkpoint -> client.request(path+"checkpoint",Map.of("assignmentId",assignment.get("id"),"incarnation",incarnation,
                "messageId",UUID.randomUUID().toString(),"sequence",sequence.incrementAndGet(),"checkpoint",checkpoint)))
            .withData((Map<String,Object>)claim.getOrDefault("data",Map.of()))
            .withMetadata((Map<String,Object>)claim.getOrDefault("metadata",Map.of()));
        StepResult result;
        try {
            context.checkControl();
            Object live=null;
            if (resource!=null) {
                var provider=providers.get(providerKey);
                if (provider==null) throw new AutomationValidationException("MISSING_PROVIDER","Worker has no provider for the assigned resource");
                live=sessions.get(id);
                if (live==null) { live=provider.acquire(context); sessions.put(id,live); }
                provider.ensureValid(live);
            }
            result=handler.execute(context.withResource(live));
        } catch (AutomationException expected) {
            result=expected.result();
            if (expected.effect()==AutomationException.Effect.UNKNOWN) report(path,assignment,expected);
        } catch (Exception unexpected) {
            result=StepResult.failed("HANDLER_EXCEPTION","unknown"); report(path,assignment,unexpected);
        }
        var body=Map.of("assignmentId",assignment.get("id"),"incarnation",incarnation,"messageId",UUID.randomUUID().toString(),"result",result);
        Map<String,Object> envelope=new LinkedHashMap<>();
        envelope.put("path",path); envelope.put("runId",id); envelope.put("resource",resource); envelope.put("provider",providerKey); envelope.put("body",body);
        Path file=spool.resolve(body.get("messageId")+".json"); persist(file,envelope); deliver(file);
    }
    private void report(String path, Map<String,Object> assignment, Exception failure) {
        var stack=new StringWriter(); failure.printStackTrace(new PrintWriter(stack));
        String trace=stack.toString(), message=String.valueOf(failure.getMessage());
        try {
            client.request(path+"exceptions",Map.of("assignmentId",assignment.get("id"),"incarnation",incarnation,
                "messageId",UUID.randomUUID().toString(),"title","Java automation step failed",
                "message",message.substring(0,Math.min(message.length(),4000)),"exceptionClass",failure.getClass().getName(),
                "stackTrace",trace.substring(0,Math.min(trace.length(),32000))));
        } catch (AutomationException loggingUnavailable) { /* Best-effort diagnostics never replace the authoritative step result. */ }
    }
    private List<Path> pending() throws IOException {
        try (var files=Files.list(spool)) { return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList(); }
    }
    public void deliverPending() throws IOException { for (var file:pending()) deliver(file); }
    @SuppressWarnings("unchecked") private void deliver(Path file) throws IOException {
        var envelope=mapper.readValue(file.toFile(),new TypeReference<Map<String,Object>>(){});
        String path=(String)envelope.get("path");
        var body=(Map<String,Object>)envelope.get("body");
        var receipt=client.request(path+"result",body);
        if (Boolean.TRUE.equals(receipt.get("cleanupRequired")) && envelope.get("resource")!=null && !envelope.containsKey("release")) {
            boolean cleaned=false;
            Object session=sessions.remove(envelope.get("runId"));
            try { if (session!=null) { providers.get(envelope.getOrDefault("provider",envelope.get("resource"))).release(session); cleaned=true; } }
            catch (Exception uncertainCleanup) { /* Report uncertainty instead of inventing cleanup success. */ }
            envelope.put("release",Map.of("assignmentId",body.get("assignmentId"),"incarnation",body.get("incarnation"),"cleaned",cleaned));
            persist(file,envelope);
        }
        if (envelope.containsKey("release")) client.request(path+"release",envelope.get("release"));
        Files.delete(file);
    }
    private void persist(Path file, Map<String,Object> value) throws IOException {
        Path temporary=Files.createTempFile(spool,"pending-",".tmp");
        try {
            byte[] bytes=mapper.writeValueAsBytes(value);
            try (var channel=FileChannel.open(temporary,StandardOpenOption.WRITE)) {
                var buffer=ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
            }
            try { Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unavailable) { Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
