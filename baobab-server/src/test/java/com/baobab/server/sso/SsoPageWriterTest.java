package com.baobab.server.sso;

import com.baobab.server.branding.BrandingService;
import com.baobab.server.branding.BrandingView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SsoPageWriterTest {

    @Test
    void showsTheBackgroundAndKeepsItsAddressInsideTheStyles() throws Exception {
        String page = signIn("#16895A", "/files/public/default/1/my hills\").png?a=1&b=2</style>");

        assertThat(page).contains("url(\"/baobab/files/public/default/1/my%20hills%22%29.png?a=1&b=2%3C/style%3E\")");
    }

    @ParameterizedTest
    @CsvSource({"#16895A,#ffffff", "#ffd60a,#111113"})
    void writesOnTheBrandColourInWhatReadsBest(String brand, String text) throws Exception {
        assertThat(signIn(brand, null)).contains("--brand: " + brand + "; --on-brand: " + text);
    }

    private static String signIn(String colour, String background) throws Exception {
        BrandingService branding = mock(BrandingService.class);
        when(branding.resolve(any())).thenReturn(new BrandingView("Northwind", colour, null, null, null, null, null, false,
                null, null, background, null, null));
        when(branding.signInStyles(any())).thenReturn("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContextPath("/baobab");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SsoPageWriter(new SsoTemplates(), branding, JsonMapper.builder().build())
                .write(request, response, "default", null, 200, "sign-in", Map.of());
        return response.getContentAsString();
    }
}
