package com.baobab.core.service;

import com.baobab.core.audit.AuditFields;
import com.baobab.core.controller.BaobabActions;
import com.baobab.core.document.AuditEvent;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

@Service
@BaobabActions({AuditFields.READ_INSTALLATION, AuditFields.REPLAY})
public class AuditEventService extends DocumentService<AuditEvent> {
    public AuditEventService(BaobabDB db,BResourceRegistry registry) {super(db,registry,AuditEvent.class);}
    @Override protected void beforeSave(AuditEvent event) {throw new BaobabValidationException("Use AuditRecorder to append audit events");}
    @Override protected boolean cachesDocuments() {return false;}
}
