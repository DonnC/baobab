package com.baobab.core.service;

import com.baobab.core.document.InstalledAppEvent;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class InstalledAppEventService extends DocumentService<InstalledAppEvent> {

    public InstalledAppEventService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, InstalledAppEvent.class);
    }
}
