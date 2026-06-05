package com.baobab.core.service;

import com.baobab.core.controller.ControllerRegistry;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;

import java.time.Clock;

/**
 * Deprecated compatibility shim for the earlier resource-centric service name.
 */
@Deprecated(forRemoval = false)
public class BaseResourceService extends BaseDocumentService {

    public BaseResourceService(
            BResourceRegistry documentDefinitionRegistry,
            BaobabListQueryPlanner listQueryPlanner,
            BaobabDB baobabDB,
            NamingService namingService,
            HookManager hookManager,
            ControllerRegistry controllerRegistry,
            Clock clock) {
        super(documentDefinitionRegistry, listQueryPlanner, baobabDB, namingService, hookManager, controllerRegistry,
                clock);
    }
}
