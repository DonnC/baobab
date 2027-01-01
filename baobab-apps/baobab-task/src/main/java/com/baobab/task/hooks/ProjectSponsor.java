package com.baobab.task.hooks;

import com.baobab.core.Baobab;
import com.baobab.core.document.RecordShare;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.security.RecordGrant;
import com.baobab.task.document.Project;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Keeps the project's Sponsor relation in step with its Sponsor field. The relation lets that person activate this
 * project, and only this one, without the Project Lead role (see {@code baobab/relations/Project.relations.json}).
 */
@Component
public class ProjectSponsor {
    static final String SPONSOR = "sponsor";

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, order = 40)
    public void keepSponsor(Project project, HookContext context) {
        String sponsor = project.fieldValue(SPONSOR, String.class);
        // Task decides who the sponsor is, so it gives and ends the relation itself, whoever saved the project.
        Baobab.asSystem(() -> {
            boolean held = false;
            for (RecordShare share : Baobab.sharing().shares(project)) {
                if (!SPONSOR.equals(share.getRelation())) continue;
                if (Objects.equals(share.getRecipientId(), sponsor)) held = true;
                else Baobab.sharing().endRelation(project, share.getRecipientId(), SPONSOR);
            }
            if (sponsor != null && !sponsor.isBlank() && !held)
                Baobab.sharing().share(project, RecordGrant.user(sponsor).as(SPONSOR).because("Project sponsor"));
            return null;
        });
    }
}
