package com.baobab.task.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.workflow.WorkflowCheck;
import org.springframework.stereotype.Component;

/**
 * An example workflow check: a timesheet is sent for approval only with hours a person could work in a day. Timesheet
 * Approval names it on Submit and Resubmit ({@code "check": "task.hours_logged"}); a refusal shows its message and
 * nothing moves.
 */
@Component
public class TimesheetHoursCheck implements WorkflowCheck {
    static final double MAX_HOURS = 24;

    @Override
    public String name() {
        return "task.hours_logged";
    }

    @Override
    public String label() {
        return "Hours are logged";
    }

    @Override
    public String description() {
        return "The timesheet has more than 0 and at most 24 hours";
    }

    @Override
    public void check(BaobabDocument record, String action) {
        double hours = TimesheetOvertime.hours(record);
        if (hours <= 0) throw new BaobabValidationException("Log the hours worked before you " + action.toLowerCase() + ".");
        if (hours > MAX_HOURS) throw new BaobabValidationException("A day has at most 24 hours; this timesheet has " + hours + ".");
    }
}
