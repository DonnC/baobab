package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs against a real port: the servlet container, not the controller, refuses a file that is too large. */
@SpringBootTest(classes = BaobabServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureRestTestClient
class BaobabUploadLimitIntegrationTest {

    @Autowired private RestTestClient rest;

    @Test
    void aFileWithinTheDefaultLimitIsStored() {
        upload(file(19)).expectStatus().is2xxSuccessful();
    }

    @Test
    void aFileOverTheLimitIsRefusedWithTheLimit() {
        ProblemDetail problem = upload(file(21)).expectStatus().isEqualTo(413)
                .expectBody(ProblemDetail.class).returnResult().getResponseBody();

        assertThat(problem.getProperties()).containsEntry("code", "ERR-HTTP-413");
        assertThat(problem.getDetail()).contains("at most 20 MB");
    }

    @Test
    void aMissingParameterIsNamed() {
        LinkedMultiValueMap<String, Object> form = file(1);
        form.remove("documentType");

        ProblemDetail problem = upload(form).expectStatus().isBadRequest()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class).returnResult().getResponseBody();

        assertThat(problem.getDetail()).contains("documentType");
        assertThat(problem.getInstance()).hasToString("/api/core/files/upload");
    }

    private RestTestClient.ResponseSpec upload(LinkedMultiValueMap<String, Object> form) {
        return rest.post().uri("/api/core/files/upload")
                .header("X-Baobab-Tenant", "tenant-alpha").header("X-Baobab-Actor", "developer@baobab.local")
                .contentType(MediaType.MULTIPART_FORM_DATA).body(form).exchange();
    }

    private static LinkedMultiValueMap<String, Object> file(int megabytes) {
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "File");
        form.add("file", new ByteArrayResource(new byte[megabytes * 1024 * 1024]) {
            @Override public String getFilename() { return "large.bin"; }
        });
        return form;
    }
}
