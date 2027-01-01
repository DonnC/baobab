package com.baobab.organization.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.workflow.WorkflowScope;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Limits on who may act on a step: people of the request's unit, or of it and every unit above it. */
@Configuration
public class OrganizationScopes {

    @Bean
    WorkflowScope sameUnit(UnitPeople people) {
        return new WorkflowScope() {
            public String name() { return "organization.same-unit"; }
            public String label() { return "People in the request's unit"; }
            public String description() { return "Only people assigned to the unit on the request."; }
            public boolean covers(String user, BaobabDocument record) {
                return people.unitOf(record).map(unit -> people.unitsOf(user).contains(unit)).orElse(false);
            }
        };
    }

    @Bean
    WorkflowScope unitAndAbove(UnitPeople people) {
        return new WorkflowScope() {
            public String name() { return "organization.unit-and-above"; }
            public String label() { return "People in the request's unit or a unit above"; }
            public String description() { return "People assigned to the unit on the request, or to any unit it sits under."; }
            public boolean covers(String user, BaobabDocument record) {
                Set<UUID> mine = people.unitsOf(user);
                return !mine.isEmpty() && people.unitOf(record).map(unit -> people.lineOf(unit).stream().anyMatch(mine::contains)).orElse(false);
            }
        };
    }
}
