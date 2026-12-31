package com.baobab.server.shared;

import com.baobab.core.cache.BaobabCache;
import com.baobab.core.cache.BaobabCached;
import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.exception.BaobabConfigurationException;
import java.lang.reflect.Method;
import java.time.Duration;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.AbstractAdvisingBeanPostProcessor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.annotation.AnnotatedElementUtils;

/** Puts {@link BaobabCached} methods behind {@code Baobab.cache(name)}. */
final class CachedMethods extends AbstractAdvisingBeanPostProcessor {

    /** Carries a checked exception out of the cache's compute step and back to the caller unchanged. */
    private static final class Thrown extends RuntimeException {
        Thrown(Throwable cause) {
            super(null, cause, false, false);
        }
    }

    CachedMethods(ObjectProvider<BaobabSharedCaches> caches) {
        MethodInterceptor cached = invocation -> {
            Class<?> target = invocation.getThis() == null ? invocation.getMethod().getDeclaringClass()
                    : AopUtils.getTargetClass(invocation.getThis());
            Method method = AopUtils.getMostSpecificMethod(invocation.getMethod(), target);
            BaobabCached marked = AnnotatedElementUtils.findMergedAnnotation(method, BaobabCached.class);
            if (marked == null) return invocation.proceed();
            if (method.getReturnType() == void.class) {
                throw new BaobabConfigurationException("@BaobabCached method " + target.getSimpleName() + "." + method.getName()
                        + " returns nothing, so there is nothing to cache.");
            }
            BaobabCache cache = caches.getObject().named(marked.name());
            cache = switch (marked.scope()) {
                case USER -> cache.perUser();
                case SITE -> cache.siteWide();
                case WORKSPACE -> cache;
            };
            Duration ttl = ttl(marked, method);
            try {
                return cache.get(BaobabCached.Key.of(invocation.getArguments()), method.getGenericReturnType(), ttl, () -> {
                    try {
                        return invocation.proceed();
                    } catch (RuntimeException | Error unchecked) {
                        throw unchecked;
                    } catch (Throwable checked) {
                        throw new Thrown(checked);
                    }
                });
            } catch (Thrown thrown) {
                throw thrown.getCause();
            }
        };
        this.advisor = new DefaultPointcutAdvisor(AnnotationMatchingPointcut.forMethodAnnotation(BaobabCached.class), cached);
        setBeforeExistingAdvisors(true);
    }

    private static Duration ttl(BaobabCached marked, Method method) {
        try {
            return DurationStyle.detectAndParse(marked.ttl());
        } catch (RuntimeException invalid) {
            throw new BaobabConfigurationException("@BaobabCached on " + method.getName() + " has ttl \"" + marked.ttl()
                    + "\"; use 30s, 10m, 2h, 1d or PT10M.", invalid);
        }
    }
}
