package com.baobab.core.service;

import com.baobab.core.document.InstalledApp;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class InstalledAppDocumentService extends DocumentService<InstalledApp> {

    public InstalledAppDocumentService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, InstalledApp.class);
    }
}
