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
}
