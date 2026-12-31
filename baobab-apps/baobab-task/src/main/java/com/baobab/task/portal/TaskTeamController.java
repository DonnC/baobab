package com.baobab.task.portal;

import com.baobab.core.Baobab;
import com.baobab.core.limit.BaobabRateLimit;
import com.baobab.core.shared.Ranked;
import com.baobab.task.live.TaskActivity;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Team numbers for the portal, from Baobab's shared rankings and unique counts. Assignees are user ids. */
@RestController
@RequestMapping("/api/task/portal")
public class TaskTeamController {

    public record Team(List<Ranked> doneThisMonth, long peopleToday, long peopleThisWeek) {}

    /** Who finished the most tasks this month (top 5), and how many different people worked on tasks. */
    @GetMapping("/team")
    @PreAuthorize("hasPermission('Task', 'READ_RECORDS')")
    @BaobabRateLimit(max = 60)
    public Team team() {
        var people = Baobab.uniques(TaskActivity.PEOPLE_WORKING);
        return new Team(Baobab.rankings(TaskActivity.doneByThisMonth()).top(5), people.count(), people.countLastDays(7));
    }

    /**
     * Who last worked on a project and when, from {@code Baobab.redis("task")}: no database query beyond the
     * permission-checked read of the project. 404 when the person may not see the project or nobody has worked on it.
     */
    @GetMapping("/projects/{name}/last-worked")
    @PreAuthorize("hasPermission('Project', 'READ_RECORDS')")
    @BaobabRateLimit(max = 120)
    public org.springframework.http.ResponseEntity<TaskActivity.LastWorked> lastWorked(
            @org.springframework.web.bind.annotation.PathVariable String name) {
        return Baobab.get("Project", name)
                .flatMap(project -> TaskActivity.lastWorked(project.getId()))
                .map(org.springframework.http.ResponseEntity::ok)
                .orElseGet(() -> org.springframework.http.ResponseEntity.notFound().build());
    }
}
