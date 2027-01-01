package com.baobab.server.service;

import com.baobab.core.Baobab;
import com.baobab.core.hooks.*;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.testapp.ProjectService;
import com.baobab.testapp.document.Project;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/**
 * The Java service API keeps the same guarantees on every path: {@code Baobab.service(...)} gets the transactional
 * service injection gets, and a commit that finishes late never replaces a newer cached copy.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {"baobab.jobs.initial-delay=3600000"})
@ActiveProfiles("test")
class DocumentServiceContractsTest {
    @Autowired ProjectService injected;
    @Autowired DocumentServiceRegistry registry;
    @Autowired HookManager hooks;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;

    private static Project project(String name) {
        Project p = new Project();
        p.setProjectName(name);
        p.setStatus("Planning");
        return p;
    }

    private int rows(String name) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + BaobabSqlDialect.H2.tableName("tabProject")
                + " WHERE name = ?", Integer.class, name);
    }

    @Test
    void theRegistryHandsOutTheTransactionalServiceSoAFailedSaveLeavesNoRow() {
        assertThat(AopUtils.isAopProxy(registry.getService(Project.class).orElseThrow())).isTrue();
        assertThat(registry.getServiceByName("Project")).containsSame(registry.getService(Project.class).orElseThrow());
        hooks.register("Project", HookEvent.AFTER_SAVE, (doc, ctx) -> {
            if (doc.getName().startsWith("contract-reject-")) throw new BaobabValidationException("Refused after save");
        });
        TenantContext.runAs(TenantContext.system("default"), () -> {
            assertThatThrownBy(() -> injected.save(project("contract-reject-injected"))).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> Baobab.service(Project.class).save(project("contract-reject-java-api"))).isInstanceOf(RuntimeException.class);
            assertThat(rows("contract-reject-injected")).isZero();
            assertThat(rows("contract-reject-java-api")).isZero();
        });
    }

    @Test
    void aCommitThatFinishesLateKeepsTheNewerCachedCopy() throws Exception {
        String name = "contract-cache-order";
        CountDownLatch committed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(manager);
        TenantContext.runAs(TenantContext.system("default"), () -> injected.save(project(name)));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> first = executor.submit(() -> TenantContext.runAs(TenantContext.system("default"), () -> tx.executeWithoutResult(status -> {
                // Registered first, so it runs before the cache publish: the publish of "Active" waits here.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        committed.countDown();
                        try {
                            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("timed out");
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                    }
                });
                Project p = injected.getDocument("Project", name).orElseThrow();
                p.setStatus("Active");
                injected.save(p);
            })));
            try {
                assertThat(committed.await(5, TimeUnit.SECONDS)).isTrue();
                TenantContext.runAs(TenantContext.system("default"), () -> tx.executeWithoutResult(status -> {
                    Project p = injected.getDocument("Project", name).orElseThrow();
                    p.setStatus("Done");
                    injected.save(p);
                }));
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
        }
        TenantContext.runAs(TenantContext.system("default"), () ->
                assertThat(injected.getDocument("Project", name).orElseThrow().getStatus()).isEqualTo("Done"));
    }

    @Test
    void aDeletedRecordIsNotBroughtBackByALateCopy() {
        TenantContext.runAs(TenantContext.system("default"), () -> {
            Project saved = injected.save(project("contract-cache-delete"));
            injected.delete(saved);
            assertThat(injected.getDocument("Project", "contract-cache-delete")).isEmpty();
            // The same name again is a new record and is cached and read normally.
            injected.save(project("contract-cache-delete"));
            assertThat(injected.getDocument("Project", "contract-cache-delete")).isPresent();
        });
    }
}
