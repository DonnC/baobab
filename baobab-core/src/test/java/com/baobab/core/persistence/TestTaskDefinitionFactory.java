package com.baobab.core.persistence;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;

import java.util.List;

/**
 * Shared test fixture for the Task metadata used across persistence and runtime tests.
 *
 * <p>The production metadata is loaded from JSON at runtime, but the tests keep a
 * local in-memory definition so core-module tests can stay focused on behavior
 * without depending on classpath scanning or the server bootstrap layer.</p>
 */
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
                "TSK-.YYYY.-.#####",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, false, false),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-priority", "priority", "Priority", BFieldType.SELECT, FieldStorage.PHYSICAL, true, true, true),
                        new BFieldDefinition("task-due-date", "due_date", "Due Date", BFieldType.DATE, FieldStorage.PHYSICAL, false, true, true),
                        new BFieldDefinition("task-assigned-to", "assigned_to", "Assigned To", BFieldType.LINK, FieldStorage.JSONB, false, false, false)
                )
        );
    }
}
