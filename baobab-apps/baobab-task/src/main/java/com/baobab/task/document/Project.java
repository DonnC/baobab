package com.baobab.task.document;

public class Project extends _Project {

    public void assignPrimaryTask(Task task) {
        setTask(task == null ? null : task.getName());
        setTaskDoc(task);
    }
}
