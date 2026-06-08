package com.baobab.task.document;

/**
 * Developer-owned public Task document extension point.
 *
 * <p>Custom business logic belongs here so the generated private model can be
 * safely regenerated later without overwriting handwritten behavior.</p>
 */
public class Task extends _Task {

    public SubTaskItem addSubTask(String title, String assignedTo) {
        SubTaskItem subTaskItem = new SubTaskItem();
        subTaskItem.setTitle(title);
        subTaskItem.setAssignedTo(assignedTo);
        subTaskItem.setStatus("Todo");
        getSubTaskItems().add(subTaskItem);
        return subTaskItem;
    }
}
