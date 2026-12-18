package com.baobab.task.hooks;

import com.baobab.core.exception.ErrorCode;
import com.baobab.core.exception.ErrorCodeCatalog;
import java.util.List;
import org.springframework.stereotype.Component;

/** The Task app's error codes. People see the code with the message, and find what it means in Desk's search. */
@Component
public class TaskErrors implements ErrorCodeCatalog {

    public static final ErrorCode SUB_TASK_TOO_LATE = new ErrorCode("TASK-10", "SUB_TASK_TOO_LATE", 400,
            "A sub task is due after its task.", "Move the sub task's due date forward, or give the task more time.");
    public static final ErrorCode ALREADY_DONE = new ErrorCode("TASK-11", "ALREADY_DONE", 409,
            "The task is already done.", "Change its status first if the work has to start again.");

    @Override
    public List<ErrorCode> codes() {
        return List.of(SUB_TASK_TOO_LATE, ALREADY_DONE);
    }
}
