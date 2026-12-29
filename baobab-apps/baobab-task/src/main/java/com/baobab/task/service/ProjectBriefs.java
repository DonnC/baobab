package com.baobab.task.service;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.files.BaobabFiles;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;

/**
 * The project brief: the Project brief print layout as a PDF, with the letterhead and a QR code of the reference,
 * attached to the project. Made once the activation is saved, off the request, so a slow printout never holds it up.
 */
@Component
public class ProjectBriefs {
    static final String LAYOUT = "Project brief";
    static final String FOLDER = "project-briefs";

    /** Makes the brief after the current transaction commits; a failure goes to the Exception Log, not to the person. */
    public void afterActivation(String project) {
        Baobab.async().name("task.project-brief").afterCommit(() -> attach(project));
    }

    /** Prints and attaches the brief now. Task makes it, so it prints and attaches as the framework. */
    public BaobabFiles.Stored attach(String project) {
        return Baobab.asSystem(() -> {
            byte[] pdf;
            try {
                pdf = Baobab.print().pdf("Project", project, LAYOUT);
            } catch (BaobabNotFoundException renamed) {
                // An administrator renamed or turned off the layout: print the form instead.
                pdf = Baobab.print().pdf("Project", project, "form");
            }
            return Baobab.files().store(project + "-brief.pdf", new ByteArrayInputStream(pdf),
                    BaobabFiles.Options.in(FOLDER).attachTo("Project", project).contentType("application/pdf").replacing());
        });
    }
}
