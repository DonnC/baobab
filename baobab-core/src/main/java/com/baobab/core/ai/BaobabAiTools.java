package com.baobab.core.ai;

import org.springframework.stereotype.Component;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A bean whose Spring AI {@code @Tool} methods the assistant may use. Mark a method that changes something with
 * {@code requiresConfirmation = true}: the user is asked each time before it runs.
 *
 * <pre>{@code
 * @BaobabAiTools
 * class LeaveTools {
 *     @Tool(description = "Days of leave an employee has left this year.")
 *     int leaveBalance(String employee) { ... }
 *
 *     @Tool(description = "Book leave for an employee.", requiresConfirmation = true)
 *     String bookLeave(String employee, LocalDate from, LocalDate to) { ... }
 * }
 * }</pre>
 *
 * <p>Implement {@link BaobabAiTool} instead to word the question yourself, or to offer the tool only to some users.</p>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Component
public @interface BaobabAiTools {
}
