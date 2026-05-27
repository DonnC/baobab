package com.baobab.core.naming;

import com.baobab.core.metadata.BResourceDefinition;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Generates business-readable document names from metadata-defined naming series.
 *
 * <p>The current implementation supports the naming tokens already used in the
 * Baobab planning documents: {@code .YYYY.}, {@code .YY.}, {@code .YYYYMM.},
 * and a trailing numeric segment made of {@code #} characters. The resolved
 * calendar prefix becomes part of the sequence scope so yearly or monthly
 * sequences reset naturally.</p>
 */
@RequiredArgsConstructor
public class NamingService {

    private final SequenceValueStore sequenceValueStore;
    private final Clock clock;

    /**
     * Generates the next business name for the given resource and tenant.
     *
     * @param definition resource metadata containing the naming expression
     * @param tenantId active tenant identity
     * @return next generated name
     */
    public String nextName(BResourceDefinition definition, String tenantId) {
        NamingPattern pattern = NamingPattern.parse(definition.autoname());
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        String prefix = pattern.resolvePrefix(today);
        long nextValue = sequenceValueStore.nextValue(SequenceScope.builder()
                .tenantId(tenantId)
                .resourceName(definition.resourceName())
                .resolvedPrefix(prefix)
                .digits(pattern.sequenceDigits())
                .build());
        return prefix + formatSequence(nextValue, pattern.sequenceDigits());
    }

    private String formatSequence(long value, int digits) {
        return String.format("%0" + digits + "d", value);
    }

    private record NamingPattern(String prefixTemplate, int sequenceDigits) {

        private static NamingPattern parse(String expression) {
            int firstHash = expression.indexOf('#');
            int lastHash = expression.lastIndexOf('#');
            if (firstHash < 0 || lastHash < firstHash) {
                throw new IllegalArgumentException("Naming series must contain a numeric sequence token");
            }
            String prefix = expression.substring(0, firstHash);
            if (prefix.endsWith(".")) {
                prefix = prefix.substring(0, prefix.length() - 1);
            }
            return new NamingPattern(prefix, lastHash - firstHash + 1);
        }

        private String resolvePrefix(LocalDate date) {
            return prefixTemplate
                    .replace(".YYYYMM.", date.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM")))
                    .replace(".YYYY.", Integer.toString(date.getYear()))
                    .replace(".YY.", String.format("%02d", date.getYear() % 100));
        }
    }
}
