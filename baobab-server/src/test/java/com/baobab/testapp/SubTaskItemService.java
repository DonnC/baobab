package com.baobab.testapp;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.testapp.document.SubTaskItem;
import org.springframework.stereotype.Service;

@Service
public class SubTaskItemService extends DocumentService<SubTaskItem> {
    public SubTaskItemService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, SubTaskItem.class);
    }
}
