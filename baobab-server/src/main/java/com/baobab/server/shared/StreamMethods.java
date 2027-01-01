package com.baobab.server.shared;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.stream.BaobabOnStream;
import com.baobab.core.stream.BaobabStreams;
import com.baobab.core.stream.StreamEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.util.ReflectionUtils;

/** Finds every bean method marked {@link BaobabOnStream}, and starts handling those streams once the server is ready. */
final class StreamMethods implements BeanPostProcessor, ApplicationListener<ApplicationReadyEvent> {

    private record Found(String stream, String group, Object bean, Method method) {}

    private final ObjectProvider<BaobabStreams> streams;
    private final List<Found> found = new CopyOnWriteArrayList<>();

    StreamMethods(ObjectProvider<BaobabStreams> streams) {
        this.streams = streams;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        Class<?> type = AopUtils.getTargetClass(bean);
        ReflectionUtils.doWithMethods(type, method -> {
            if (method.getParameterCount() != 1 || method.getParameterTypes()[0] != StreamEvent.class) {
                throw new BaobabConfigurationException("@BaobabOnStream method " + beanName + "." + method.getName()
                        + " must take one StreamEvent.");
            }
            Method target = AopUtils.selectInvocableMethod(method, bean.getClass());
            ReflectionUtils.makeAccessible(target);
            BaobabOnStream marked = method.getAnnotation(BaobabOnStream.class);
            found.add(new Found(marked.stream(), marked.group(), bean, target));
        }, method -> method.isAnnotationPresent(BaobabOnStream.class));
        return bean;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent ready) {
        if (ready.getApplicationContext().getParent() != null) return;
        BaobabStreams all = streams.getObject();
        for (Found handler : found) {
            all.handle(handler.stream(), handler.group(), event -> {
                try {
                    handler.method().invoke(handler.bean(), event);
                } catch (InvocationTargetException failed) {
                    if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                    throw new IllegalStateException(failed.getCause());
                } catch (IllegalAccessException blocked) {
                    throw new IllegalStateException(blocked);
                }
            });
        }
        found.clear();
    }
}
