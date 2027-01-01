package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

public class InMemoryBResourceRegistry implements BResourceRegistry {

    private final Map<String, BResourceDefinition> definitions = new ConcurrentHashMap<>();
    private final Map<String, List<UnaryOperator<BResourceDefinition>>> rules = new ConcurrentHashMap<>();

    @Override
    public void register(BResourceDefinition definition) {
        otherOwner(definition.resourceName(), definition.module()).ifPresent(owner -> {
            throw new BaobabConfigurationException("Document type " + definition.resourceName()
                    + " is defined by the app " + owner + " and again by " + definition.module()
                    + ". Each document type name belongs to one app: rename one of them, or extend " + owner
                    + "'s type with custom fields and hooks.");
        });
        definitions.put(definition.resourceName(), applyRules(definition));
        tableRows = null;
    }

    /** Types kept as table rows, worked out once per change of definitions. */
    private volatile Set<String> tableRows;

    @Override
    public boolean isTableRows(String resourceName) {
        Set<String> known = tableRows;
        if (known == null) {
            known = definitions.values().stream().flatMap(definition -> definition.fields().stream())
                    .filter(field -> field.fieldtype() == BFieldType.TABLE && field.options() != null)
                    .map(BFieldDefinition::options).collect(Collectors.toUnmodifiableSet());
            tableRows = known;
        }
        return known.contains(resourceName);
    }

    @Override
    public void require(String resourceName, UnaryOperator<BResourceDefinition> rule) {
        rules.computeIfAbsent(resourceName, name -> new CopyOnWriteArrayList<>()).add(rule);
        definitions.computeIfPresent(resourceName, (name, definition) -> rule.apply(definition));
        tableRows = null;
    }

    private BResourceDefinition applyRules(BResourceDefinition definition) {
        BResourceDefinition result = definition;
        for (UnaryOperator<BResourceDefinition> rule : rules.getOrDefault(definition.resourceName(), List.of())) {
            result = rule.apply(result);
        }
        return result;
    }

    @Override
    public void unregister(String resourceName) {
        definitions.remove(resourceName);
        tableRows = null;
    }

    @Override
    public Optional<BResourceDefinition> find(String resourceName) {
        return Optional.ofNullable(definitions.get(resourceName));
    }

    @Override
    public Collection<BResourceDefinition> listAll() {
        return definitions.values();
    }
}
