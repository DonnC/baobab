package com.baobab.core.service;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.naming.InMemorySequenceValueStore;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaseResourceServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldPrepareCreateUsingTenantNamingAndMetadataAwareInsertPlanning() {
        BResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(taskDefinition());
        BaseResourceService service = new BaseResourceService(
                registry,
                new BaobabListQueryPlanner(),
                baobabDB(),
                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                new HookManager(),
                FIXED_CLOCK
        );
        TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

        ResourceCreatePlan plan = service.prepareCreate("Task", "demo@example.com", Map.of(
                "subject", "Review onboarding flow",
                "status", "Open",
                "priority", "Medium",
                "description", "Confirm required documents"
        ));

        assertThat(plan.resource().getTenantId()).isEqualTo("tenant-a");
        assertThat(plan.resource().getName()).isEqualTo("TSK-2026-00001");
        assertThat(plan.insertStatement().sql()).contains("INSERT INTO tabTask");
        assertThat(plan.insertStatement().parameters()).contains("Review onboarding flow");
    }

    @Test
    void shouldRejectCreateWhenARequiredFieldIsMissing() {
        BResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(taskDefinition());
        BaseResourceService service = new BaseResourceService(
                registry,
                new BaobabListQueryPlanner(),
                baobabDB(),
                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                new HookManager(),
                FIXED_CLOCK
        );
        TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

        assertThatThrownBy(() -> service.prepareCreate("Task", "demo@example.com", Map.of(
                "status", "Open",
                "priority", "Medium"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("subject");
    }

    @Test
    void shouldApplyTaskDefaultsDuringCreatePreparation() {
        BResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(taskDefinition());
        BaseResourceService service = new BaseResourceService(
                registry,
                new BaobabListQueryPlanner(),
                baobabDB(),
                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                new HookManager(),
                FIXED_CLOCK
        );
        TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

        ResourceCreatePlan plan = service.prepareCreate("Task", "demo@example.com", Map.of(
                "subject", "Review onboarding flow"
        ));

        assertThat(plan.resource().getAdditionalData())
                .containsEntry("status", "Open")
                .containsEntry("priority", "Medium");
    }

    private static BResourceDefinition taskDefinition() {
        return new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-.YYYY.-.#####",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-priority", "priority", "Priority", BFieldType.SELECT, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, false, false)
                )
        );
    }

    private BaobabDB baobabDB() {
        return new BaobabDB(new ObjectMapper().findAndRegisterModules(), new BaobabListQueryPlanner());
    }
}
