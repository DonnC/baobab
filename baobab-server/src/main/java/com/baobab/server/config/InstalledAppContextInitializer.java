package com.baobab.server.config;

import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Discover app configurations before Spring parses @Bean methods and conditional beans. */
public final class InstalledAppContextInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        if (!(context instanceof BeanDefinitionRegistry registry))
            throw new IllegalStateException("Installed apps require a bean-definition registry context");
        var registrar = new InstalledAppComponentRegistrar();
        registrar.setEnvironment(context.getEnvironment());
        registrar.postProcessBeanDefinitionRegistry(registry);
        registrar.postProcessBeanFactory(context.getBeanFactory());
        if (registrar.installedClassLoader() != null) context.setClassLoader(registrar.installedClassLoader());
    }
}
