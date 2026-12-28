package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * OpenID Connect back-channel logout: when someone's sign-in to a Server app ends, Baobab posts a signed logout token
 * to the app's Sign-out Notice Address, so the app can end its own session at once instead of when its token runs out.
 * Notices are sent off the request, a few at a time, with short time limits; one that fails is logged, not retried (the
 * app's tokens stop working anyway).
 */
@Slf4j
class SignOutNotices {

    static final String EVENT = "http://schemas.openid.net/event/backchannel-logout";
    private static final Duration LIMIT = Duration.ofSeconds(5);
    /** Notices in flight at once, so ending thousands of sign-ins cannot open thousands of connections. */
    private static final int AT_ONCE = 8;

    private final NimbusJwtEncoder encoder;
    private final SigningKeys keys;
    private final SsoProperties settings;
    private final HttpClient http;
    private final ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore room = new Semaphore(AT_ONCE);

    SignOutNotices(SigningKeys keys, SsoProperties settings) {
        this(keys, settings, HttpClient.newBuilder().connectTimeout(LIMIT).followRedirects(HttpClient.Redirect.NEVER).build());
    }

    SignOutNotices(SigningKeys keys, SsoProperties settings, HttpClient http) {
        this.encoder = new NimbusJwtEncoder((JWKSource<SecurityContext>) keys);
        this.keys = keys;
        this.settings = settings;
        this.http = http;
    }

    /** Tells {@code app} that the person with this subject signed out, when it asked to be told. */
    void send(ConnectedApp app, String subject) {
        send(app, List.of(subject));
    }

    /** The same for several people of one app, one notice each. */
    void send(ConnectedApp app, List<String> subjects) {
        String address = app.signOutNoticeAddress();
        if (address == null || subjects.isEmpty()) return;
        String issuer = issuer();
        if (issuer == null) {
            log.warn("Sign-out notices to {} were not sent: set baobab.security.sso.issuer so they can say who sent them.", app.getClientId());
            return;
        }
        for (String subject : subjects) {
            String token = token(issuer, app.getClientId(), subject);
            senders.submit(() -> post(app.getClientId(), address, token));
        }
    }

    String token(String issuer, String clientId, String subject) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(clientId)).subject(subject)
                .issuedAt(now).expiresAt(now.plus(Duration.ofMinutes(2))).id(UUID.randomUUID().toString())
                .claim("events", Map.of(EVENT, Map.of())).build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.current()).type("logout+jwt").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private void post(String clientId, String address, String token) {
        try {
            room.acquire();
            try {
                HttpResponse<Void> answer = http.send(HttpRequest.newBuilder(URI.create(address)).timeout(LIMIT)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("logout_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)))
                        .build(), HttpResponse.BodyHandlers.discarding());
                if (answer.statusCode() >= 300) {
                    log.warn("The sign-out notice to {} was refused with {}.", clientId, answer.statusCode());
                }
            } finally {
                room.release();
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception failed) {
            log.warn("The sign-out notice to {} could not be sent: {}", clientId, failed.getMessage());
        }
    }

    /** The configured address, or this request's, as the tokens Baobab signs name it. */
    private String issuer() {
        if (StringUtils.hasText(settings.issuer())) return settings.issuer();
        try {
            return ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        } catch (IllegalStateException noRequest) {
            return null;
        }
    }
}
