package com.baobab.core.persistence;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;

import java.util.List;

public final class TestTaskDefinitionFactory {

    private TestTaskDefinitionFactory() {
    }

    public static BResourceDefinition taskDefinition() {
        return new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-{YYYY}-{#####}",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT,
                                FieldStorage.JSONB, false, null, false, false),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, true, "Open", true, true)));
    }
}
