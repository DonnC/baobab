package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.generator.BaobabSchema;
import com.baobab.core.generator.SchemaDifference;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Where the database differs from the document definitions, for the documents the caller may design. */
@RestController
@RequestMapping("/api/system/schema")
@RequiredArgsConstructor
public class SchemaController {

    private static final String DESIGN = "design";

    private final BResourceRegistry registry;
    private final BaobabSchema schema;

    /** @param checked how many document types were compared */
    public record Result(int checked, List<SchemaDifference> differences) {}

    @GetMapping
    public Result differences(@RequestParam(required = false) String document) {
        if (document != null) {
            Baobab.requirePermission(document, DESIGN);
            if (registry.find(document).isEmpty()) {
                throw new BaobabNotFoundException("Document type", document);
            }
            return new Result(1, schema.differences(document));
        }
        Set<String> all = registry.listAll().stream().map(BResourceDefinition::resourceName).collect(Collectors.toSet());
        Set<String> mine = all.stream().filter(type -> Baobab.can(type, DESIGN)).collect(Collectors.toSet());
        if (mine.isEmpty()) {
            throw new BaobabPermissionDeniedException("Not permitted to design any document");
        }
        // A table no document uses belongs to nobody, so only someone who may design everything sees it.
        return new Result(mine.size(), schema.differences().stream()
                .filter(difference -> difference.document() == null ? mine.size() == all.size() : mine.contains(difference.document()))
                .toList());
    }
}
