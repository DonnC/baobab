package com.baobab.server.auth;

import com.baobab.server.BaobabServerApplication;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabJsonUtils;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.test.context.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import javax.net.ssl.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Explicit developer-run proof. Uses real directory reads, but only an isolated test database. */
@EnabledIfEnvironmentVariable(named="BAOBAB_LIVE_AD_TEST",matches="true")
@SpringBootTest(classes=BaobabServerApplication.class,properties={
    "baobab.security.authentication.ad.enabled=true", "baobab.security.authentication.ad.source=ad-live-test",
    "baobab.security.development-actor-auth-enabled=false", "baobab.scheduling.enabled=false",
    "logging.level.root=WARN", "spring.main.banner-mode=off"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("test") @DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class NativeAdLiveIntegrationTest {
    private static SSLContext previousTls;
    @Autowired BaobabAuthenticationGateway gateway;
    @Autowired BaobabIdentityUsers identities;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;

    private static String required(String key) {
        String value=System.getenv(key);
        if(value==null || value.isBlank()) throw new BaobabConfigurationException("Missing live AD test input: "+key);
        return value;
    }
    @DynamicPropertySource static void directory(DynamicPropertyRegistry properties) {
        try {
            previousTls=SSLContext.getDefault();
            var trust=KeyStore.getInstance("PKCS12");
            char[] password=required("AD_PROBE_TRUSTSTORE_PASSWORD").toCharArray();
            try(var input=Files.newInputStream(Path.of(required("AD_PROBE_TRUSTSTORE")))) { trust.load(input,password); }
            finally { Arrays.fill(password,'\0'); }
            var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(trust);
            var tls=SSLContext.getInstance("TLS");tls.init(null,managers.getTrustManagers(),new SecureRandom());
            SSLContext.setDefault(tls);
        } catch(Exception error) { throw new BaobabConfigurationException("Could not configure isolated live AD test TLS",error); }
        for(String key:List.of("url","base","bind-user","bind-password","user-filter"))
            properties.add("baobab.security.authentication.ad."+key,()->required("AD_PROBE_"+key.toUpperCase(Locale.ROOT).replace('-','_')));
    }
    @AfterAll static void restoreTls() { if(previousTls!=null) SSLContext.setDefault(previousTls); }
    private static String digest(Collection<String> emails) throws Exception {
        String text=emails.stream().map(value->value.trim().toLowerCase(Locale.ROOT)).sorted().collect(Collectors.joining("\n"));
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
    @Test void fetchAndSearchMatchTheConfiguredDirectory() throws Exception {
        var provider=gateway.current();
        assertThat(provider.source().equals("ad-live-test")).isTrue();
        var page=provider.searchUsers(new BaobabUserQuery("default","",25,null));
        assertThat(page.users()).isNotEmpty();
        assertThat(digest(page.users().stream().map(BaobabUserProfile::email).toList()).equals(required("AD_PROBE_SAMPLE_DIGEST"))).isTrue();
        var target=provider.findUser("default",required("AD_PROBE_TARGET")).orElseThrow();
        assertThat(target.enabled()).isEqualTo(Boolean.parseBoolean(required("AD_PROBE_TARGET_ENABLED")));
        assertThat(provider.findUser("default",target.externalId()).map(value->value.externalId().equals(target.externalId())).orElse(false)).isTrue();
        var matches=provider.searchUsers(new BaobabUserQuery("default",target.email(),25,null));
        assertThat(matches.users().size()).isEqualTo(1);
        assertThat(matches.users().get(0).externalId().equals(target.externalId())).isTrue();
        assertThat(provider.searchUsers(new BaobabUserQuery("default","missing-"+UUID.randomUUID()+"@invalid.example",25,null)).users()).isEmpty();
        List<String> emails=new ArrayList<>();int[] pages={0};
        provider.sync(new BaobabUserQuery("default","",100,null),batch->{
            pages[0]++;batch.forEach(profile->emails.add(profile.email()));
            if(emails.size()>5000) throw new BaobabConfigurationException("Live AD read probe exceeded its safety cap");
        });
        assertThat(emails.size()).isEqualTo(Integer.parseInt(required("AD_PROBE_TOTAL")));
        assertThat(digest(emails).equals(required("AD_PROBE_TOTAL_DIGEST"))).isTrue();
        System.out.println("LIVE AD READ PASS: sample="+page.users().size()+", total="+emails.size()+", pages="+pages[0]+", Python email-set parity=true, exact search=true, stable ID lookup=true");
        assertThat(Objects.toString(target.firstName(),"").equals(Objects.toString(System.getenv("AD_PROBE_TARGET_FIRST"),""))).isTrue();
        assertThat(Objects.toString(target.lastName(),"").equals(Objects.toString(System.getenv("AD_PROBE_TARGET_LAST"),""))).isTrue();
        System.out.println("LIVE AD PROFILE PASS: givenName, surname and account-state mapping=true");
    }
    @Test @EnabledIfEnvironmentVariable(named="AD_PROBE_LOGIN_EMAIL",matches=".+@.+")
    void verifiedDirectoryUserCanLoginAndUseItsSession() throws Exception {
        var provider=gateway.current();
        var target=provider.findUser("default",required("AD_PROBE_LOGIN_EMAIL")).orElseThrow();
        assertThat(target.enabled()).isTrue();
        TenantContext.runAs(TenantContext.system("default"),()->identities.upsert(provider.source(),target));
        String request=BaobabJsonUtils.toJson(Map.of("username",required("AD_PROBE_LOGIN_EMAIL"),"password",required("AD_PROBE_LOGIN_PASSWORD")));
        var login=mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant","default").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andReturn().getResponse();
        var body=json.readTree(login.getContentAsString());
        String token=body.path("accessToken").asString("");assertThat(!token.isBlank()).isTrue();
        assertThat(body.path("user").path("email").asString("").equalsIgnoreCase(target.email())).isTrue();
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token).header("X-Baobab-Tenant","default"))
                .andExpect(status().isOk());
        System.out.println("LIVE AD LOGIN PASS: controller authentication and session=true");
    }
}
