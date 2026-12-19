package com.baobab.testapp;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.testapp.document.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** An annotated hook, beside the listener classes. */
@Slf4j
@Component
public class TestAppHooks {
    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
    public void projectSaved(Project project, HookContext context) {
        log.debug("Saved project {}", project.getName());
    }
}
