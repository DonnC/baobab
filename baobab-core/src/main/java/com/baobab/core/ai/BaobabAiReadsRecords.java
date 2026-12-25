package com.baobab.core.ai;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an assistant {@code @Tool} method on a {@link BaobabAiTools} bean that returns record data. The assistant asks
 * the user before it runs, as it does for its own record reads, honours "allow for this chat", and records the read in
 * the audit log. Tools that return only metadata or guidance need no mark.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabAiReadsRecords {
    /** What Desk shows on the card, such as "Read your approvals"; the tool's name in words when empty. */
    String value() default "";
}
