package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "baobab.bootstrap.workspace=target/test-runtime-schema")
@ActiveProfiles("test")
class BaobabRollbackIntegrationTest {
    @Autowired DocumentService<BaobabDocument> documents;
    @Autowired PlatformTransactionManager transactions;
    @AfterEach void cleanup() { TenantContext.clear(); }

    @Test
    void rolledBackInsertCannotBeFetchedFromSharedCache() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of(), false));
        var inserted = new TransactionTemplate(transactions).execute(status -> {
            var project = new GenericDocument();
            project.setResourceType("Project");
            documents.hydrateDocument("Project", project, Map.of("project_name", "Rollback probe", "status", "Draft"));
            var saved = documents.insert("Project", project);
            status.setRollbackOnly();
            return saved;
        });
        assertThat(inserted).isNotNull();
        assertThat(documents.getDocument("Project", inserted.getName())).isEmpty();
    }
}
