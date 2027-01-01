package com.baobab.core.naming;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NamingServiceTest {

    private static final BResourceDefinition TASK_DEFINITION = new BResourceDefinition(
            "Task",
            "Task",
            "task",
            "tabTask",
            true,
            "TSK-{YYYY}-{#####}",
            List.of(
                    new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true)
            )
    );

    @Test
    void shouldGenerateIncrementingNamesForSameTenantAndPeriod() {
        NamingService namingService = new NamingService(
                new InMemorySequenceValueStore(),
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );

        String first = namingService.nextName(TASK_DEFINITION, "tenant-a");
        String second = namingService.nextName(TASK_DEFINITION, "tenant-a");

        assertThat(first).isEqualTo("TSK-2026-00001");
        assertThat(second).isEqualTo("TSK-2026-00002");
    }

    @Test
    void shouldIsolateNamingSequencesPerTenant() {
        NamingService namingService = new NamingService(
                new InMemorySequenceValueStore(),
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );

        String tenantA = namingService.nextName(TASK_DEFINITION, "tenant-a");
        String tenantB = namingService.nextName(TASK_DEFINITION, "tenant-b");

        assertThat(tenantA).isEqualTo("TSK-2026-00001");
        assertThat(tenantB).isEqualTo("TSK-2026-00001");
    }

    @Test
    void shouldResetSequenceWhenResolvedPrefixChanges() {
        InMemorySequenceValueStore store = new InMemorySequenceValueStore();
        NamingService may = new NamingService(
                store,
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );
        NamingService june = new NamingService(
                store,
                Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC)
        );
        BResourceDefinition loanDefinition = new BResourceDefinition(
                "Loan",
                "Loan",
                "loans",
                "tabLoan",
                true,
                "LOAN-{YYYY}{MM}-{####}",
                List.of(new BFieldDefinition("loan-amount", "amount", "Amount", BFieldType.CURRENCY, FieldStorage.PHYSICAL, true, null, true, true))
        );

        String mayName = may.nextName(loanDefinition, "tenant-a");
        String juneName = june.nextName(loanDefinition, "tenant-a");

        assertThat(mayName).isEqualTo("LOAN-202605-0001");
        assertThat(juneName).isEqualTo("LOAN-202606-0001");
    }

    @Test
    void shouldSupportBraceDelimitedDateAndSequenceTokens() {
        NamingService namingService = new NamingService(
                new InMemorySequenceValueStore(),
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );
        BResourceDefinition definition = new BResourceDefinition(
                "Statement",
                "Statement",
                "accounts",
                "tabStatement",
                true,
                "ST-{YY}{MM}{DD}-{##}",
                List.of(new BFieldDefinition("statement-title", "title", "Title", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true))
        );

        String generated = namingService.nextName(definition, "tenant-a");

        assertThat(generated).isEqualTo("ST-260527-01");
    }

    @Test
    void shouldSupportFieldTokensInsideNamingSeries() {
        NamingService namingService = new NamingService(
                new InMemorySequenceValueStore(),
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );
        BResourceDefinition definition = new BResourceDefinition(
                "Project",
                "Project",
                "task",
                "tabProject",
                true,
                "DOC.{customer}.{title}-{###}",
                List.of(
                        new BFieldDefinition("project-customer", "customer", "Customer", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("project-title", "title", "Title", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true)
                )
        );

        String generated = namingService.nextName(definition, "tenant-a", fieldname -> switch (fieldname) {
            case "customer" -> "ACME";
            case "title" -> "Alpha";
            default -> null;
        });

        assertThat(generated).isEqualTo("DOC.ACME.Alpha-001");
    }

    @Test
    void shouldKeepTheSequenceWhereThePatternPutsIt() {
        NamingService namingService = new NamingService(
                new InMemorySequenceValueStore(),
                Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC)
        );
        BResourceDefinition definition = new BResourceDefinition(
                "Invoice",
                "Invoice",
                "accounts",
                "tabInvoice",
                true,
                "INV-{####}-{YYYY}",
                List.of(new BFieldDefinition("invoice-title", "title", "Title", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true))
        );

        assertThat(namingService.nextName(definition, "tenant-a")).isEqualTo("INV-0001-2026");
        assertThat(namingService.nextName(definition, "tenant-a")).isEqualTo("INV-0002-2026");
    }

    @Test
    void shouldReportABlankNamingFieldAsAValidationError() {
        NamingService namingService = new NamingService(new InMemorySequenceValueStore(), Clock.systemUTC());
        BResourceDefinition definition = new BResourceDefinition(
                "Project", "Project", "task", "tabProject", true, "{customer}-{###}",
                List.of(new BFieldDefinition("project-customer", "customer", "Customer", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true)));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> namingService.nextName(definition, "tenant-a", fieldname -> ""))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("customer");
    }
}
