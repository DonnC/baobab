package com.baobab.organization.workflow;

import com.baobab.core.workflow.WorkflowSuperiors;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** "Ask their superior" in workflows: the Organization app's answer (see {@link OrganizationDirectory#superiorOf}). */
@Component
@Order(100)
public class OrganizationSuperiors implements WorkflowSuperiors {
    private final OrganizationDirectory directory;

    public OrganizationSuperiors(OrganizationDirectory directory) {
        this.directory = directory;
    }

    @Override
    public Optional<String> superiorOf(String email) {
        return directory.superiorOf(email).map(OrganizationDirectory.Superior::email);
    }
}
