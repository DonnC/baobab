package com.baobab.core.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BaobabDurationsTest {

    @Test
    void readsDurationsTheWayPeopleTypeThemLikeDeskDoes() {
        assertThat(BaobabDurations.parse("1d 2h 30m")).contains(95_400L);
        assertThat(BaobabDurations.parse("90m")).contains(5_400L);
        assertThat(BaobabDurations.parse("1h30")).contains(5_400L);
        assertThat(BaobabDurations.parse("1:30")).contains(5_400L);
        assertThat(BaobabDurations.parse("45s")).contains(45L);
        assertThat(BaobabDurations.parse("15")).contains(900L);
        assertThat(BaobabDurations.parse("1.5h")).contains(5_400L);
        assertThat(BaobabDurations.parse("soon")).isEmpty();
        assertThat(BaobabDurations.parse("1h soon")).isEmpty();
        assertThat(BaobabDurations.parse("")).isEmpty();
    }

    @Test
    void showsDurationsShort() {
        assertThat(BaobabDurations.format(95_400)).isEqualTo("1d 2h 30m");
        assertThat(BaobabDurations.format(45)).isEqualTo("45s");
        assertThat(BaobabDurations.format(0)).isEqualTo("0m");
        assertThat(BaobabDurations.format(-3_600)).isEqualTo("-1h");
        assertThat(BaobabDurations.format(null)).isEmpty();
    }
}
