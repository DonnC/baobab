package com.baobab.task.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.workflow.WorkflowCondition;
import org.springframework.stereotype.Component;

/**
 * An example workflow condition: a timesheet over 10 hours goes to Overtime Review instead of Lead Approval. Timesheet
 * Approval names it on a move ({@code "when": "task.overtime"}); the first move whose condition holds is taken.
 */
@Component
public class TimesheetOvertime implements WorkflowCondition {
    static final double OVERTIME_HOURS = 10;

    @Override
    public String name() {
        return "task.overtime";
    }

    @Override
    public String label() {
        return "Overtime";
    }

    @Override
    public String description() {
        return "The timesheet has more than 10 hours";
    }

    @Override
    public boolean test(BaobabDocument record) {
        return hours(record) > OVERTIME_HOURS;
    }

    static double hours(BaobabDocument record) {
        Object value = record.fieldValue("hours");
        if (value instanceof Number number) return number.doubleValue();
        try {
            return value == null ? 0 : Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }
}
