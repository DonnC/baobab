package com.baobab.core.service;

import com.baobab.core.document.ClientScript;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static com.baobab.core.utils.BaobabTextUtils.requireText;

@Service
@Slf4j
public class ClientScriptService extends DocumentService<ClientScript> {

    public ClientScriptService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ClientScript.class);
    }

    @Override
    protected void beforeValidate(ClientScript doc) {
        doc.setDocumentType(requireText(doc.getDocumentType(), "Client script document type"));
        doc.setScript(requireText(doc.getScript(), "Client script body"));
        if (doc.getEnabled() == null) {
            doc.setEnabled(Boolean.TRUE);
        }
        if (doc.getScriptVersion() == null || doc.getScriptVersion().isBlank()) {
            doc.setScriptVersion("1.0.0");
        } else {
            doc.setScriptVersion(doc.getScriptVersion().trim());
        }
    }
}
