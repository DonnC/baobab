package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs against a real port: the servlet container, not the controller, refuses a file that is too large. */
@SpringBootTest(classes = BaobabServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureTestRestTemplate
class BaobabUploadLimitIntegrationTest {

    @Autowired private TestRestTemplate rest;

    @Test
    void aFileWithinTheDefaultLimitIsStored() {
        ResponseEntity<String> response = rest.postForEntity("/api/core/files/upload", file(19), String.class);

        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.getBody()).isTrue();
    }

    @Test
    void aFileOverTheLimitIsRefusedWithTheLimit() {
        ResponseEntity<BaobabErrorResponse> response = rest.postForEntity("/api/core/files/upload", file(21),
                BaobabErrorResponse.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody().code()).isEqualTo("ERR-HTTP-413");
        assertThat(response.getBody().message()).contains("at most 20 MB");
    }

    @Test
    void aMissingParameterIsNamed() {
        HttpEntity<LinkedMultiValueMap<String, Object>> upload = file(1);
        upload.getBody().remove("documentType");

        ResponseEntity<BaobabErrorResponse> response = rest.postForEntity("/api/core/files/upload", upload,
                BaobabErrorResponse.class);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().message()).contains("documentType");
    }

    private static HttpEntity<LinkedMultiValueMap<String, Object>> file(int megabytes) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Baobab-Tenant", "tenant-alpha");
        headers.set("X-Baobab-Actor", "developer@baobab.local");
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("documentType", "File");
        form.add("file", new ByteArrayResource(new byte[megabytes * 1024 * 1024]) {
            @Override public String getFilename() { return "large.bin"; }
        });
        return new HttpEntity<>(form, headers);
    }
}
