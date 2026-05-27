package com.baobab.server.config;

import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.module.InMemoryBaobabAppRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BaobabCoreConfiguration {

    @Bean
    public BResourceRegistry bResourceRegistry() {
        return new InMemoryBResourceRegistry();
    }

    @Bean
    public BaobabAppRegistry baobabAppRegistry() {
        return new InMemoryBaobabAppRegistry();
    }

    @Bean
    public BaobabListQueryPlanner baobabListQueryPlanner() {
        return new BaobabListQueryPlanner();
    }

    @Bean
    public HookManager hookManager() {
        return new HookManager();
    }
}
