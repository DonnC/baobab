package com.baobab.server.imports;

import com.baobab.core.utils.BaobabUpgradeMaintenance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.file.Path;

/** Bounded background work; durable run/row locks also coordinate workers on separate servers. */
@Component
public class ImportWorker {
    private static final Logger LOG=LoggerFactory.getLogger(ImportWorker.class);
    private final ImportService imports;
    private volatile boolean ready;
    @Value("${baobab.scheduling.enabled:true}") private boolean enabled;
    @Value("${baobab.bootstrap.workspaceRoot:}") private String workspace;
    public ImportWorker(ImportService imports) {this.imports=imports;}
    @EventListener(ApplicationReadyEvent.class) public void ready() {ready=true;}
    @Scheduled(fixedDelayString="${baobab.imports.poll-interval:2000}", initialDelayString="${baobab.imports.initial-delay:2000}")
    public void poll() {
        if(!ready || !enabled || BaobabUpgradeMaintenance.isActive(Path.of(workspace))) return;
        try { for(String id:imports.due()) for(int i=0;i<25 && imports.advance(id);i++) { /* bounded row transactions */ } }
        catch(RuntimeException e) {LOG.error("Import worker poll failed",e);}
    }
}
