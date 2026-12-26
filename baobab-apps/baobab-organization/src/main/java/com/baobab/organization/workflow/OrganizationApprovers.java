package com.baobab.organization.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.workflow.WorkflowApprovers;
import com.baobab.organization.directory.OrganizationSettingsCache;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Approvers a workflow step can pick: the manager or the head of the request's unit (or the nearest unit above). */
@Configuration
public class OrganizationApprovers {

    @Bean
    WorkflowApprovers unitManager(UnitPeople people, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-manager"; }
            public String label() { return "Manager of the request's unit"; }
            public String description() { return "The Manager of the unit on the request; if it has none, the Manager of the nearest unit above."; }
            public List<String> approvers(BaobabDocument record) { return people.holderFor(record, settings.managerId(), "Manager"); }
        };
    }

    @Bean
    WorkflowApprovers unitHead(UnitPeople people, OrganizationSettingsCache settings) {
        return new WorkflowApprovers() {
            public String name() { return "organization.unit-head"; }
            public String label() { return "Head of the request's unit"; }
            public String description() { return "The Head of the unit on the request; if it has none, the Head of the nearest unit above."; }
            public List<String> approvers(BaobabDocument record) { return people.holderFor(record, settings.headId(), "Head"); }
        };
    }
}
