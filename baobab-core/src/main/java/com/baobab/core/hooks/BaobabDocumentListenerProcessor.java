package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

/**
 * Discovers structured document lifecycle listeners and registers them in the
 * hook manager.
 */
@Component
public class BaobabDocumentListenerProcessor implements BeanPostProcessor {

    private final HookManager hookManager;

    public BaobabDocumentListenerProcessor(HookManager hookManager) {
        this.hookManager = hookManager;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (!(bean instanceof BaobabDocumentListener<?> listener)) {
            return bean;
        }

        Class<?> targetClass = AopUtils.getTargetClass(bean);
        String documentType = resolveDocumentType(targetClass);
        int order = listener.order();

        registerIfOverridden(targetClass, documentType, order, HookEvent.BEFORE_VALIDATE, "onBeforeValidate",
                listener::onBeforeValidate);
        registerIfOverridden(targetClass, documentType, order, HookEvent.BEFORE_SAVE, "onBeforeSave",
                listener::onBeforeSave);
        registerIfOverridden(targetClass, documentType, order, HookEvent.AFTER_SAVE, "onAfterSave",
                listener::onAfterSave);
        registerIfOverridden(targetClass, documentType, order, HookEvent.BEFORE_DELETE, "onBeforeDelete",
                listener::onBeforeDelete);
        registerIfOverridden(targetClass, documentType, order, HookEvent.AFTER_DELETE, "onAfterDelete",
                listener::onAfterDelete);
        return bean;
    }

    private void registerIfOverridden(
            Class<?> targetClass,
            String documentType,
            int order,
            HookEvent event,
            String methodName,
            ListenerInvocation invocation) {
        if (!overridesMethod(targetClass, methodName)) {
            return;
        }
        hookManager.registerDocumentListener(
                documentType,
                event,
                order,
                (document, context) -> invocation.invoke(context),
                targetClass.getSimpleName() + "#" + methodName);
    }

    private boolean overridesMethod(Class<?> targetClass, String methodName) {
        try {
            Method method = targetClass.getMethod(methodName, HookContext.class);
            return method.getDeclaringClass() != BaobabDocumentListener.class;
        } catch (NoSuchMethodException exception) {
            throw new BaobabValidationException(
                    "Document listener " + targetClass.getName() + " is missing method " + methodName,
                    exception);
        }
    }

    private String resolveDocumentType(Class<?> targetClass) {
        ResolvableType listenerType = ResolvableType.forClass(targetClass).as(BaobabDocumentListener.class);
        Class<?> documentClass = listenerType.getGeneric(0).resolve();
        if (documentClass == null || !BaobabDocument.class.isAssignableFrom(documentClass)) {
            throw new BaobabValidationException(
                    "Could not resolve Baobab document type for listener " + targetClass.getName());
        }
        return documentClass.getSimpleName();
    }

    @FunctionalInterface
    private interface ListenerInvocation {
        void invoke(HookContext context);
    }
}
