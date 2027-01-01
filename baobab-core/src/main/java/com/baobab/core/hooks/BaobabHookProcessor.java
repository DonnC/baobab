package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.exception.BaobabValidationException;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Map;
import org.springframework.util.ClassUtils;

/**
 * Spring BeanPostProcessor that discovers and registers @BaobabHook methods.
 */
@Component
public class BaobabHookProcessor implements BeanPostProcessor {

    private final ObjectProvider<HookManager> hookManagerProvider;

    public BaobabHookProcessor(ObjectProvider<HookManager> hookManagerProvider) {
        this.hookManagerProvider = hookManagerProvider;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof HookManager) {
            return bean;
        }
        Class<?> targetClass = bean.getClass();
        Map<Method, BaobabHook> annotatedMethods = MethodIntrospector.selectMethods(targetClass,
                (MethodIntrospector.MetadataLookup<BaobabHook>) method -> AnnotatedElementUtils
                        .findMergedAnnotation(method, BaobabHook.class));
        if (annotatedMethods.isEmpty()) {
            return bean;
        }
        HookManager hookManager = hookManagerProvider.getObject();

        for (Map.Entry<Method, BaobabHook> entry : annotatedMethods.entrySet()) {
            Method method = entry.getKey();
            BaobabHook annotation = entry.getValue();
            DocumentHook hook = (document, context) -> invokeHookMethod(bean, method, document, context);
            // Class and method: unique per hook, and the same on every server and after a restart.
            String key = ClassUtils.getUserClass(targetClass).getName() + "#" + method.getName();

            if ("*".equals(annotation.resource())) {
                if (annotation.mode() != HookExecutionMode.ASYNC) {
                    throw new IllegalStateException("A hook on every document type must run after the save: add mode = ASYNC to " + key + ".");
                }
                hookManager.registerEveryDocument(annotation.event(), annotation.order(), hook, key);
            } else if (annotation.mode() == HookExecutionMode.ASYNC) {
                hookManager.registerAsync(annotation.resource(), annotation.event(), annotation.order(), hook, key);
            } else {
                hookManager.register(annotation.resource(), annotation.event(), annotation.order(), hook, key);
            }
        }

        return bean;
    }

    private void invokeHookMethod(Object bean, Method method, Document document,
            HookContext context) {
        try {
            method.setAccessible(true);
            Object[] arguments = resolveArguments(method, (BaobabDocument) document, context);
            method.invoke(bean, arguments);
        } catch (Exception exception) {
            throw new BaobabHookInvocationException("Failed to execute Baobab hook: " + method.getName(), exception);
        }
    }

    private Object[] resolveArguments(Method method, BaobabDocument document, HookContext context) {
        Class<?>[] parameterTypes = method.getParameterTypes();
        Object[] arguments = new Object[parameterTypes.length];

        for (int i = 0; i < parameterTypes.length; i++) {
            Class<?> parameterType = parameterTypes[i];
            if (HookContext.class.isAssignableFrom(parameterType)) {
                arguments[i] = context;
            } else if (parameterType.isInstance(document)) {
                arguments[i] = document;
            } else if (BaobabDocument.class.isAssignableFrom(parameterType)) {
                throw new BaobabValidationException(
                        "Hook method parameter type does not match document instance: " + parameterType.getName());
            } else {
                throw new BaobabValidationException(
                        "Unsupported hook method parameter type: " + parameterType.getName());
            }
        }

        return arguments;
    }
}
