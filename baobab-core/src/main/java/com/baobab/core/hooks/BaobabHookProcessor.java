package com.baobab.core.hooks;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Map;

/**
 * Spring BeanPostProcessor that discovers and registers @BaobabHook methods.
 */
@Component
public class BaobabHookProcessor implements BeanPostProcessor {

    private final HookManager hookManager;

    public BaobabHookProcessor(HookManager hookManager) {
        this.hookManager = hookManager;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> targetClass = bean.getClass();
        Map<Method, BaobabHook> annotatedMethods = MethodIntrospector.selectMethods(targetClass,
                (MethodIntrospector.MetadataLookup<BaobabHook>) method -> AnnotatedElementUtils
                        .findMergedAnnotation(method, BaobabHook.class));

        if (!annotatedMethods.isEmpty()) {
            for (Map.Entry<Method, BaobabHook> entry : annotatedMethods.entrySet()) {
                Method method = entry.getKey();
                BaobabHook annotation = entry.getValue();

                hookManager.register(annotation.resource(), annotation.event(), (document, context) -> {
                    try {
                        method.setAccessible(true);
                        method.invoke(bean, document, context);
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to execute Baobab hook: " + method.getName(), e);
                    }
                });
            }
        }
        return bean;
    }
}
