package com.baobab.core.job;

import com.baobab.core.exception.BaobabJobException;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import java.lang.reflect.Method;
import java.util.*;
import static com.baobab.core.exception.BaobabJobException.Reason.INVALID_HANDLER;

/** Submission and execution share exactly the same handler contract. */
final class JobMethods {
    private JobMethods() {}
    static Method find(ApplicationContext context, String bean, String method) {
        try { return find(context.getBean(bean), method); }
        catch (BeansException error) { throw new BaobabJobException(INVALID_HANDLER, "No background job bean " + bean, error); }
    }
    static Method find(Object bean, String name) {
        List<Method> matches = Arrays.stream(ClassUtils.getUserClass(bean).getMethods())
                .filter(method -> method.getName().equals(name) && AnnotatedElementUtils.hasAnnotation(method, BaobabJob.class))
                .filter(method -> method.getParameterCount() == 0 || method.getParameterCount() == 1
                        && (method.getParameterTypes()[0] == Map.class || method.getParameterTypes()[0] == JobContext.class)).toList();
        if (matches.size() != 1) throw new BaobabJobException(INVALID_HANDLER, "Expected one @BaobabJob method " + name + " taking no arguments, Map or JobContext");
        return matches.get(0);
    }
}
