package com.baobab.core.security;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocumentPermissionTest {

    @Test
    void grantsOnlyTheActionsItHolds() {
        BaobabDocumentPermission approver = new BaobabDocumentPermission(true, true, false, false, false, false, Set.of("approve"));

        assertThat(approver.allows("approve")).isTrue();
        assertThat(approver.allows(" Approve ")).isTrue();
        assertThat(approver.allows("reject")).isFalse();
        assertThat(approver.allows("write")).isFalse();
    }

    @Test
    void mergesActionsAcrossRolesAndFullHoldsEveryAction() {
        BaobabDocumentPermission merged = new BaobabDocumentPermission(true, true, false, false, false, false, Set.of("approve"))
                .merge(new BaobabDocumentPermission(true, false, false, true, false, false, Set.of("reject")));

        assertThat(merged.actions()).containsExactlyInAnyOrder("approve", "reject");
        assertThat(merged.write()).isTrue();
        assertThat(BaobabDocumentPermission.full().allows("dispatch")).isTrue();
        assertThat(BaobabDocumentPermission.none().allows("dispatch")).isFalse();
    }

    @Test
    void readsActionsStoredAsLinesCommasOrLists() {
        assertThat(BaobabDocumentPermission.parseActions("Approve, reject\n dispatch ,")).containsExactly("approve", "dispatch", "reject");
        assertThat(BaobabDocumentPermission.parseActions(List.of("Approve", " "))).containsExactly("approve");
        assertThat(BaobabDocumentPermission.parseActions(null)).isEmpty();
    }
}
