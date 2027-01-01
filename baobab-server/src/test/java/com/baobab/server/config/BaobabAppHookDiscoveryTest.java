package com.baobab.server.config;

import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = BaobabServerApplication.class)
@ActiveProfiles("test")
class BaobabAppHookDiscoveryTest {

    @Autowired
    private HookManager hookManager;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void shouldDiscoverAppDocumentListenerBeansAndRegisterTheirHooks() {
        assertThat(applicationContext.containsBean("projectDocumentListener")).isTrue();
        assertThat(applicationContext.containsBean("taskDocumentListener")).isTrue();

        assertThat(hookManager.hasSyncHooks(
                "Project",
                HookEvent.BEFORE_VALIDATE,
                HookEvent.BEFORE_SAVE,
                HookEvent.AFTER_SAVE)).isTrue();

        assertThat(hookManager.hasSyncHooks(
                "Task",
                HookEvent.BEFORE_VALIDATE,
                HookEvent.BEFORE_SAVE,
                HookEvent.AFTER_SAVE)).isTrue();
    }
}
