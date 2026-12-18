package com.baobab.task.portal;

import com.baobab.core.exception.BaobabValidationException;
import java.util.UUID;
import org.springframework.util.StringUtils;

/** The task list's filters and page, from the address. Anything left out means no filter. */
public record TaskQuery(String query, String status, String priority, UUID project, Integer limit, Integer offset) {

    public TaskQuery {
        query = query == null ? "" : query.trim();
        limit = limit == null ? 25 : limit;
        offset = offset == null ? 0 : offset;
        status = StringUtils.hasText(status) ? status : null;
        priority = StringUtils.hasText(priority) ? priority : null;
    }
    /** Not in the constructor: Spring would report a refusal there as a server error. */
    void check() {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new BaobabValidationException("Ask for 1 to 100 tasks, from 0 onwards.");
        }
        if (query.length() > 120) {
            throw new BaobabValidationException("Search for at most 120 characters.");
        }
    }
}
