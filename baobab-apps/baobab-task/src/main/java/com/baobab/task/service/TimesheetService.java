package com.baobab.task.service;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.baobab.task.document.Timesheet;
import org.springframework.stereotype.Service;

@Service
public class TimesheetService extends DocumentService<Timesheet> {

    public TimesheetService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Timesheet.class);
    }
}
