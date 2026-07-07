package com.baobab.core.service;

import com.baobab.core.document.ClientScript;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ClientScriptService extends DocumentService<ClientScript> {

    public ClientScriptService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ClientScript.class);
    }

    @Override
    protected void beforeValidate(ClientScript doc) {
        doc.setDocumentType(requireTrimmed(doc.getDocumentType(), "Client script document type"));
        doc.setScript(requireTrimmed(doc.getScript(), "Client script body"));
        if (doc.getEnabled() == null) {
            doc.setEnabled(Boolean.TRUE);
        }
        if (doc.getScriptVersion() == null || doc.getScriptVersion().isBlank()) {
            doc.setScriptVersion("1.0.0");
        } else {
            doc.setScriptVersion(doc.getScriptVersion().trim());
        }
    }

    private String requireTrimmed(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }
}
