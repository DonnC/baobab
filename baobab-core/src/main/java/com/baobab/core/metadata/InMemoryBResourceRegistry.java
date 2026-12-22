package com.baobab.core.metadata;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBResourceRegistry implements BResourceRegistry {

    private final Map<String, BResourceDefinition> definitions = new ConcurrentHashMap<>();
    private final Map<String, java.util.List<java.util.function.UnaryOperator<BResourceDefinition>>> rules = new ConcurrentHashMap<>();

    @Override
    public void register(BResourceDefinition definition) {
        definitions.put(definition.resourceName(), applyRules(definition));
    }

    @Override
    public void require(String resourceName, java.util.function.UnaryOperator<BResourceDefinition> rule) {
        rules.computeIfAbsent(resourceName, name -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(rule);
        definitions.computeIfPresent(resourceName, (name, definition) -> rule.apply(definition));
    }

    private BResourceDefinition applyRules(BResourceDefinition definition) {
        BResourceDefinition result = definition;
        for (java.util.function.UnaryOperator<BResourceDefinition> rule : rules.getOrDefault(definition.resourceName(), java.util.List.of())) {
            result = rule.apply(result);
        }
        return result;
    }

    @Override
    public void unregister(String resourceName) {
        definitions.remove(resourceName);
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
