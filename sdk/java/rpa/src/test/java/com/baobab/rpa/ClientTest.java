package com.baobab.rpa;

import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.baobab.core.automation.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ClientTest {
    @TempDir Path directory;
    @Test void standaloneJavaClientAndWorkerUseTenantFencesAndReplayReceiptsWithoutRerunningEffects() throws Exception {
        var json=new ObjectMapper();
        var calls=new AtomicInteger(); var results=new AtomicInteger(); var cleanup=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/automation/",exchange->{
            try {
                assertEquals("Bearer test-token",exchange.getRequestHeaders().getFirst("Authorization"));
                assertEquals("tenant-a",exchange.getRequestHeaders().getFirst("X-Baobab-Tenant"));
                var body=json.readValue(exchange.getRequestBody(),Map.class);
                String path=exchange.getRequestURI().getPath();
                Object response;
                String type=String.valueOf(body==null?"":body.get("type"));
                if (path.endsWith("/api/automation/work")) response=Map.of("runId","run-a","resource","session",
                    "assignment",Map.of("id","assignment","incarnation",body.get("incarnation"),"operationKey","run-a:visit"),"input",Map.of("account","A"),"checkpoint",Map.of());
                else if (type.equals("result")) {
                    if (results.incrementAndGet()==1) { exchange.close(); return; }
                    response=Map.of("state","QUIESCING","cleanupRequired",true);
                } else if (type.equals("release")) response=Map.of("state","COMPLETED");
                else response=Map.of("control","RUN");
                byte[] bytes=json.writeValueAsBytes(response);
                exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes);
            } finally { exchange.close(); }
        });
        server.start();
        try {
            var client=new AutomationClient(URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"tenant-a","test-token");
            var provider=new AutomationResourceProvider() {
                public String key(){return "session";} public Object acquire(){return new Object();}
                public void ensureValid(Object session){} public void release(Object session){cleanup.incrementAndGet();}
            };
            var worker=new Worker(client,directory,"Java test worker",Set.of("bot.run@1"),Map.of("session",provider));
            var handler=new AutomationStep() {
                public String implementation(){return "bot.run@1";}
                public StepResult execute(AutomationStepContext ctx){calls.incrementAndGet();return StepResult.completed("DONE",Map.of());}
            };
            assertThrows(AutomationException.class,()->worker.poll(handler));
            worker.deliverPending();
            assertEquals(1,calls.get()); assertEquals(1,cleanup.get());
            assertFalse(Files.readString(directory.resolve(".scope")).contains("test-token"));
            assertThrows(AutomationValidationException.class,()->new Worker(new AutomationClient(URI.create("http://127.0.0.1:9"),"tenant-b","other"),directory,"other",Set.of(),Map.of()));
            assertTrue(client.runUrl("run-a").toString().endsWith("/desk/automation?run=run-a"));
        } finally { server.stop(0); }
    }
    @Test void remotePlaintextAndUrlCredentialsAreRejectedBeforeConnecting() {
        assertThrows(IllegalArgumentException.class,()->new AutomationClient(URI.create("http://remote.example"),"a","token"));
        assertThrows(IllegalArgumentException.class,()->new AutomationClient(URI.create("https://user:password@example.test"),"a","token"));
    }
}
