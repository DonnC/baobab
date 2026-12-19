package com.baobab.core.naming;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FetchFrom;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Generates business-readable document names from metadata-defined naming series.
 */
@RequiredArgsConstructor
public class NamingService {

    private final SequenceValueStore sequenceValueStore;
    private final Clock clock;

    public String nextName(BResourceDefinition definition, String tenantId) {
        return nextName(definition, tenantId, fieldname -> null);
    }

    public String nextName(
            BResourceDefinition definition,
            String tenantId,
            Function<String, Object> fieldValueResolver) {
        NamingPattern pattern = NamingPattern.parse(definition.autoname());
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        String prefix = pattern.resolveLiteral(today, fieldValueResolver, true);
        String suffix = pattern.resolveLiteral(today, fieldValueResolver, false);
        // Patterns ending in the sequence keep their original counter key.
        long nextValue = sequenceValueStore.nextValue(SequenceScope.builder()
                .tenantId(tenantId)
                .resourceName(definition.resourceName())
                .resolvedPrefix(suffix.isEmpty() ? prefix : prefix + "{#}" + suffix)
                .digits(pattern.sequenceDigits())
                .build());
        return prefix + formatSequence(nextValue, pattern.sequenceDigits()) + suffix;
    }

    public boolean hasPattern(BResourceDefinition definition) {
        return definition.autoname() != null && definition.autoname().contains("{");
    }

    /** Refuses a design whose names need a field it does not have, or a series that cannot be read. */
    public static void requireValid(BResourceDefinition definition) {
        String rule = definition.autoname() == null ? "" : definition.autoname().trim();
        List<String> needed;
        if (rule.startsWith("field:")) {
            needed = List.of(rule.substring("field:".length()).trim());
        } else if (rule.contains("{")) {
            try {
                needed = NamingPattern.parse(rule).segments().stream()
                        .filter(FieldSegment.class::isInstance).map(segment -> ((FieldSegment) segment).fieldname()).toList();
            } catch (BaobabConfigurationException unreadable) {
                throw new BaobabValidationException(unreadable.getMessage(), unreadable);
            }
        } else {
            return;
        }
        for (String fieldname : needed) {
            if (definition.fields().stream().noneMatch(field -> field.fieldname().equals(fieldname) && FetchFrom.copies(field))) {
                throw new BaobabValidationException("Records of " + definition.resourceLabel() + " are named from the field '"
                        + fieldname + "', which it does not have. Add the field or change how records are named.");
            }
        }
    }

    private String formatSequence(long value, int digits) {
        return String.format("%0" + digits + "d", value);
    }

    private record NamingPattern(List<Segment> segments, int sequenceDigits) {

        private static NamingPattern parse(String expression) {
            if (expression == null || expression.isBlank()) {
                throw new BaobabConfigurationException("Naming series must not be blank");
            }
            List<Segment> segments = new ArrayList<>();
            int digits = 0;
            int cursor = 0;
            while (cursor < expression.length()) {
                int open = expression.indexOf('{', cursor);
                if (open < 0) {
                    segments.add(new LiteralSegment(expression.substring(cursor)));
                    break;
                }
                if (open > cursor) {
                    segments.add(new LiteralSegment(expression.substring(cursor, open)));
                }
                int close = expression.indexOf('}', open + 1);
                if (close < 0) {
                    throw new BaobabConfigurationException("Naming series token is missing a closing brace");
                }
                String token = expression.substring(open + 1, close);
                Segment segment = parseToken(token);
                if (segment instanceof SequenceSegment sequenceSegment) {
                    digits += sequenceSegment.digits();
                }
                segments.add(segment);
                cursor = close + 1;
            }
            if (digits <= 0) {
                throw new BaobabConfigurationException("Naming series must contain a numeric sequence token");
            }
            return new NamingPattern(List.copyOf(segments), digits);
        }

        private static Segment parseToken(String token) {
            return switch (token) {
                case "YYYY" -> new DateSegment(DateTimeFormatter.ofPattern("yyyy"));
                case "YY" -> new DateSegment(DateTimeFormatter.ofPattern("yy"));
                case "MM" -> new DateSegment(DateTimeFormatter.ofPattern("MM"));
                case "DD" -> new DateSegment(DateTimeFormatter.ofPattern("dd"));
                default -> {
                    if (token.chars().allMatch(ch -> ch == '#')) {
                        yield new SequenceSegment(token.length());
                    }
                    yield new FieldSegment(token);
                }
            };
        }

        /** Renders the segments before the first sequence token, or those after it. */
        private String resolveLiteral(LocalDate date, Function<String, Object> fieldValueResolver, boolean beforeSequence) {
            StringBuilder builder = new StringBuilder();
            boolean passedSequence = false;
            for (Segment segment : segments) {
                if (segment instanceof SequenceSegment) {
                    passedSequence = true;
                    continue;
                }
                if (passedSequence != beforeSequence) {
                    builder.append(segment.render(date, fieldValueResolver));
                }
            }
            return builder.toString();
        }
    }

    private sealed interface Segment permits LiteralSegment, DateSegment, SequenceSegment, FieldSegment {
        String render(LocalDate date, Function<String, Object> fieldValueResolver);
    }

    private record LiteralSegment(String value) implements Segment {
        @Override
        public String render(LocalDate date, Function<String, Object> fieldValueResolver) {
            return value;
        }
    }

    private record DateSegment(DateTimeFormatter formatter) implements Segment {
        @Override
        public String render(LocalDate date, Function<String, Object> fieldValueResolver) {
            return formatter.format(date);
        }
    }

    private record SequenceSegment(int digits) implements Segment {
        @Override
        public String render(LocalDate date, Function<String, Object> fieldValueResolver) {
            return "";
        }
    }

    private record FieldSegment(String fieldname) implements Segment {
        @Override
        public String render(LocalDate date, Function<String, Object> fieldValueResolver) {
            Object value = fieldValueResolver.apply(fieldname);
            if (value == null || value.toString().isBlank()) {
                throw new BaobabValidationException("Fill in " + fieldname + " first; the document name is built from it.");
            }
            return value.toString();
        }
    }
}
