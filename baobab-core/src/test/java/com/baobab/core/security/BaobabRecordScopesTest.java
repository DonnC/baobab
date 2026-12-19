package com.baobab.core.security;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A scope that cannot tell which records a user may see fails; it never shows more. */
class BaobabRecordScopesTest {
    private static final FilterCriterion SENT = new FilterCriterion("from_branch", SqlFilterOperator.EQ, "North");
    private static final FilterCriterion NO_BRANCH = new FilterCriterion("to_branch", SqlFilterOperator.EQ, null);

    @Test
    void refusesAMissingValueInAnyGroup() {
        assertThatThrownBy(() -> conditions(NO_BRANCH)).isInstanceOf(IllegalStateException.class).hasMessageContaining("to_branch");
        assertThatThrownBy(() -> conditions(FilterCriterion.anyOf(List.of(SENT), List.of(NO_BRANCH))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("to_branch");
        assertThatThrownBy(() -> conditions(FilterCriterion.anyOf(List.of(SENT), List.of(FilterCriterion.anyOf(List.of(NO_BRANCH))))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("to_branch");
    }

    @Test
    void refusesAnEmptyGroupBecauseItWouldShowEveryRecord() {
        assertThatThrownBy(() -> conditions(FilterCriterion.anyOf(List.of(SENT), List.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("empty group");
    }

    @Test
    void keepsCompleteGroups() {
        FilterCriterion either = FilterCriterion.anyOf(List.of(SENT), List.of(new FilterCriterion("to_branch", SqlFilterOperator.EQ, "North")));
        assertThat(conditions(either)).containsExactly(either);
    }

    private static List<FilterCriterion> conditions(FilterCriterion condition) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("scope", (BaobabRecordScope) type -> List.of(condition));
        return new BaobabRecordScopes(beans.getBeanProvider(BaobabRecordScope.class)).conditions("Transfer");
    }
}
