package com.baobab.core.naming;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BResourceDefinition;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Generates business-readable document names from metadata-defined naming series.
 */
@RequiredArgsConstructor
public class NamingService {

    private final SequenceValueStore sequenceValueStore;
    private final Clock clock;

    public String nextName(BResourceDefinition definition, String tenantId) {
        NamingPattern pattern = NamingPattern.parse(definition.autoname());
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        String literalPrefix = pattern.resolveLiteral(today);
        long nextValue = sequenceValueStore.nextValue(SequenceScope.builder()
                .tenantId(tenantId)
                .resourceName(definition.resourceName())
                .resolvedPrefix(literalPrefix)
                .digits(pattern.sequenceDigits())
                .build());
        return literalPrefix + formatSequence(nextValue, pattern.sequenceDigits());
    }

    public boolean hasPattern(BResourceDefinition definition) {
        return definition.autoname() != null && definition.autoname().contains("{");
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
                    throw new BaobabConfigurationException("Unsupported naming token {" + token + "}");
                }
            };
        }

        private String resolveLiteral(LocalDate date) {
            StringBuilder builder = new StringBuilder();
            for (Segment segment : segments) {
                builder.append(segment.render(date));
            }
            return builder.toString();
        }
    }

    private sealed interface Segment permits LiteralSegment, DateSegment, SequenceSegment {
        String render(LocalDate date);
    }

    private record LiteralSegment(String value) implements Segment {
        @Override
        public String render(LocalDate date) {
            return value;
        }
    }

    private record DateSegment(DateTimeFormatter formatter) implements Segment {
        @Override
        public String render(LocalDate date) {
            return formatter.format(date);
        }
    }

    private record SequenceSegment(int digits) implements Segment {
        @Override
        public String render(LocalDate date) {
            return "";
        }
    }
}
