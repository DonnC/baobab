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
@SpringBootTest(classes = BaobabServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.servlet.multipart.max-file-size=2MB")
@ActiveProfiles("test")
@AutoConfigureTestRestTemplate
class BaobabUploadLimitIntegrationTest {

    @Autowired private TestRestTemplate rest;

    @Test
    void aFileOverTheLimitIsRefusedWithTheLimit() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Baobab-Tenant", "tenant-alpha");
        headers.set("X-Baobab-Actor", "developer@baobab.local");
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(new byte[12 * 1024 * 1024]) {
            @Override public String getFilename() { return "large.bin"; }
        });

        ResponseEntity<BaobabErrorResponse> response = rest.postForEntity("/api/core/files/upload",
                new HttpEntity<>(form, headers), BaobabErrorResponse.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody().code()).isEqualTo("ERR-HTTP-413");
        assertThat(response.getBody().message()).contains("at most 2 MB");
    }
}
