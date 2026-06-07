package com.baobab.task.hooks;

import com.baobab.task.document.Task;

public interface TaskAssignmentNotifier {

    void notifyAssignment(Task task, String actor);
}
