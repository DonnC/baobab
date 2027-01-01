package com.baobab.core.document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Generated-style base for {@link Workflow}. */
@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _Workflow extends BaobabDocument {

    private String workflowName;
    private String documentType;
    private String app;
    private Integer workflowVersion;
    private String status;
    private String editor;
    private String checksum;
    private String description;

    public String getDefinition() {
        return readDataValue("definition", String.class);
    }

    public void setDefinition(String definition) {
        putDataValue("definition", definition);
    }

    public Object getSteps() {
        return readDataValue("steps", Object.class);
    }

    public void setSteps(Object steps) {
        putDataValue("steps", steps);
    }

    public Object getApprovers() {
        return readDataValue("approvers", Object.class);
    }

    public void setApprovers(Object approvers) {
        putDataValue("approvers", approvers);
    }

    public Object getMoves() {
        return readDataValue("moves", Object.class);
    }

    public void setMoves(Object moves) {
        putDataValue("moves", moves);
    }

    public String getRoute() {
        return readDataValue("route", String.class);
    }

    public void setRoute(String route) {
        putDataValue("route", route);
    }

    /** Where the visual builder shows each step, by step name; drawing only. */
    public String getLayout() {
        return readDataValue("layout", String.class);
    }

    public void setLayout(String layout) {
        putDataValue("layout", layout);
    }
}
