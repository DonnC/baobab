package com.baobab.core.exception;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Every code this server can answer with: Baobab's and those of the installed apps. */
@Component
public class ErrorCodes {
    private final Map<String, ErrorCode> known = new TreeMap<>();

    public ErrorCodes(List<ErrorCodeCatalog> catalogs) {
        Map<String, String> owners = new TreeMap<>(Map.of(BaobabErrors.PREFIX, "Baobab"));
        BaobabErrors.ALL.forEach(this::add);
        for (ErrorCodeCatalog catalog : catalogs) {
            String owner = catalog.getClass().getName();
            Set<String> prefixes = catalog.codes().stream().map(ErrorCode::prefix).collect(Collectors.toSet());
            if (prefixes.size() > 1) {
                throw new BaobabConfigurationException(owner + " uses more than one error code prefix: " + prefixes);
            }
            for (String prefix : prefixes) {
                String other = owners.putIfAbsent(prefix, owner);
                if (other != null) {
                    throw new BaobabConfigurationException("Error code prefix " + prefix + " of " + owner + " is already used by " + other);
                }
            }
            catalog.codes().forEach(this::add);
        }
    }

    private void add(ErrorCode code) {
        if (known.putIfAbsent(code.code(), code) != null) {
            throw new BaobabConfigurationException("Error code " + code.code() + " is declared twice");
        }
    }

    public Collection<ErrorCode> all() {
        return List.copyOf(known.values());
    }

    public Optional<ErrorCode> find(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(known.get(code.strip().toUpperCase(Locale.ROOT).replace(' ', '-')));
    }
}
