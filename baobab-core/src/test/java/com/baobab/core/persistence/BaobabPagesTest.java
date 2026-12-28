package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Paging reads every record whatever the page size: small pages are where a silent cut would show. */
class BaobabPagesTest {

    private final List<BaobabDocument> stored = new ArrayList<>();
    private final List<Integer> asked = new ArrayList<>();

    private final BaobabPages.Reader<BaobabDocument> reader = (filters, order, size) -> {
        asked.add(size);
        assertThat(order.toString()).contains("id");
        UUID after = filters.stream().filter(f -> "id".equals(f.field()) && f.operator() == SqlFilterOperator.GT)
                .map(f -> (UUID) f.value()).findFirst().orElse(null);
        return stored.stream().sorted(Comparator.comparing(BaobabDocument::getId))
                .filter(d -> after == null || d.getId().compareTo(after) > 0).limit(size).toList();
    };

    private void store(int count) {
        for (int i = 0; i < count; i++) {
            GenericDocument document = new GenericDocument();
            document.setId(UUID.randomUUID());
            stored.add(document);
        }
    }

    @Test
    void everyRecordIsReadInPagesOfFive() {
        store(23);
        List<List<BaobabDocument>> pages = new ArrayList<>();
        long seen = BaobabPages.each(reader, List.of(), 5, pages::add);
        assertThat(seen).isEqualTo(23);
        assertThat(pages).extracting(List::size).containsExactly(5, 5, 5, 5, 3);
        assertThat(pages.stream().flatMap(List::stream).map(BaobabDocument::getId).distinct().count()).isEqualTo(23);
    }

    @Test
    void anExactMultipleEndsOnAnEmptyPage() {
        store(10);
        List<Integer> sizes = new ArrayList<>();
        assertThat(BaobabPages.each(reader, List.of(), 5, page -> sizes.add(page.size()))).isEqualTo(10);
        assertThat(sizes).containsExactly(5, 5);
        assertThat(asked).hasSize(3);
    }

    @Test
    void allReadsPastTheDefaultPageEvenWhenItIsTwo() {
        BaobabPages.useDefaultSize(2);
        try {
            store(7);
            assertThat(BaobabPages.all(reader, List.of())).hasSize(7);
            assertThat(asked).containsOnly(2);
            assertThat(asked).hasSize(4);
        } finally {
            BaobabPages.useDefaultSize(200);
        }
    }

    @Test
    void aSizeOfOneStillReadsEverything() {
        store(3);
        assertThat(BaobabPages.each(reader, List.of(), 1, page -> assertThat(page).hasSize(1))).isEqualTo(3);
    }

    @Test
    void aPageSizeOutsideTheLimitsIsFittedNotRefused() {
        store(3);
        assertThat(BaobabPages.each(reader, List.of(), 0, page -> { })).isEqualTo(3);
        assertThat(asked.getFirst()).isEqualTo(BaobabPages.defaultSize());
        asked.clear();
        assertThat(BaobabPages.each(reader, List.of(), BaobabPages.MAX_SIZE * 5, page -> { })).isEqualTo(3);
        assertThat(asked.getFirst()).isEqualTo(BaobabPages.MAX_SIZE);
        assertThat(BaobabPages.size(-4)).isEqualTo(BaobabPages.defaultSize());
    }
}
