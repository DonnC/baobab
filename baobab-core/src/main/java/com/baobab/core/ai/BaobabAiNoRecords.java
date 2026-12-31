package com.baobab.core.ai;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an assistant {@code @Tool} method on a {@link BaobabAiTools} bean that returns no record data, only guidance,
 * metadata or a calculation from its input, so it runs without asking. Its result is still checked for text that
 * reads like instructions. Without this mark or {@link BaobabAiReadsRecords}, an app's tool is treated as reading
 * records.
 *
 * <pre>{@code
 * @Tool(description = "The working days between two dates")
 * @BaobabAiNoRecords
 * public int workingDays(LocalDate from, LocalDate to) { ... }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabAiNoRecords {
}
