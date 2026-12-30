package com.baobab.server.shared;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.util.ReflectionUtils;

/** Subscribes every bean method marked {@link BaobabOnSiteEvent}. */
final class SiteEventMethods implements BeanPostProcessor {

    private final ObjectProvider<BaobabSiteEvents> events;

    SiteEventMethods(ObjectProvider<BaobabSiteEvents> events) {
        this.events = events;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        Class<?> type = AopUtils.getTargetClass(bean);
        ReflectionUtils.doWithMethods(type, method -> subscribe(bean, beanName, method),
                method -> method.isAnnotationPresent(BaobabOnSiteEvent.class));
        return bean;
    }

    private void subscribe(Object bean, String beanName, Method method) {
        if (method.getParameterCount() != 1 || method.getParameterTypes()[0] != SiteEvent.class) {
            throw new BaobabConfigurationException("@BaobabOnSiteEvent method " + beanName + "." + method.getName()
                    + " must take one SiteEvent.");
        }
        Method target = AopUtils.selectInvocableMethod(method, bean.getClass());
        ReflectionUtils.makeAccessible(target);
        events.getObject().subscribe(method.getAnnotation(BaobabOnSiteEvent.class).value(), event -> {
            try {
                target.invoke(bean, event);
            } catch (InvocationTargetException failed) {
                if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException(failed.getCause());
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(blocked);
            }
        });
    }
}
