package com.baobab.core.controller;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotation to whitelist methods for remote execution via the Baobab REST API.
 * 
 * <p>
 * Methods marked with this annotation can be called via:
 * {@code POST /api/resource/{documentType}/{name}/method/{methodName}}
 * </p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabMethod {
}
