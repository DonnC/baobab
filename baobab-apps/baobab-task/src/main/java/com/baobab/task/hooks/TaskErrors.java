package com.baobab.task.hooks;

import com.baobab.core.exception.ErrorCode;
import com.baobab.core.exception.ErrorCodeCatalog;
import org.springframework.stereotype.Component;

import java.util.List;

/** The Task app's error codes. People see the code with the message, and find what it means in Desk's search. */
@Component
public class TaskErrors implements ErrorCodeCatalog {

    public static final ErrorCode SUB_TASK_TOO_LATE = new ErrorCode("TASK-10", "SUB_TASK_TOO_LATE", 400,
            "A sub task is due after its task.", "Move the sub task's due date forward, or give the task more time.");

    @Override
    public List<ErrorCode> codes() {
        return List.of(SUB_TASK_TOO_LATE);
    }
}
