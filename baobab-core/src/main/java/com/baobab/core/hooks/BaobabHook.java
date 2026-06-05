package com.baobab.core.hooks;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BaobabHook {
    String documentType() default "";

    /**
     * Deprecated alias kept temporarily while document-native terminology is
     * phased through older samples and internal notes.
     */
    @Deprecated(forRemoval = false)
    String doctype() default "";

    HookEvent event();
}
