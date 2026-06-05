package com.baobab.core.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrgDocumentTest {

    @Test
    void shouldExposeOrganizationIdentityThroughTenantBackedAccessors() {
        TestOrgDocument document = new TestOrgDocument();

        document.setOrgId("org-acme");

        assertThat(document.getOrgId()).isEqualTo("org-acme");
        assertThat(document.getTenantId()).isEqualTo("org-acme");
    }

    private static final class TestOrgDocument extends OrgDocument {
    }
}
