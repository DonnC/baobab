package com.baobab.server.mention;

import com.baobab.core.mention.BaobabMentions;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** People to mention on a record. Mentions themselves are saved in a Comment's content. */
@RestController
@RequestMapping("/api/mentions")
@PreAuthorize("isAuthenticated()")
public class MentionController {
    private final Mentions mentions;

    public MentionController(Mentions mentions) {
        this.mentions = mentions;
    }

    @GetMapping("/{type}/{name}/people")
    public List<BaobabMentions.Person> people(@PathVariable String type, @PathVariable String name,
            @RequestParam(name = "q", required = false) String query, @RequestParam(defaultValue = "8") int limit) {
        return mentions.people(type, name, query, limit);
    }
}
