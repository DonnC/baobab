package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabNotificationException.Reason;
import com.baobab.server.http.BoundedHttp;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.routing.SystemDefaultRoutePlanner;
import org.apache.hc.client5.http.routing.HttpRoutePlanner;
import org.apache.hc.core5.http.config.Http1Config;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * HTTP for notification channels: webhooks and HTTP gateways. Spring's address filter keeps calls away from private,
 * loopback and link-local addresses unless the site allows them. Redirects
 * are not followed, only the start of an answer is read, the whole call has a time limit, and answers map to final or
 * retryable failures.
 */
@Component
public class OutboundHttp {
    /** More than any provider's answer; the rest of a longer one is never read. */
    static final int MAX_ANSWER_BYTES = 1024 * 1024;
    /** Set by the connection itself; a channel's own value would change where or how the call goes. */
    private static final Set<String> RESERVED_HEADERS = Set.of("host", "content-length", "transfer-encoding", "connection",
            "upgrade", "expect");

    private final BaobabNotificationProperties properties;
    private final DnsResolver lookup;
    private final InetAddressFilter filter;
    private final ClientHttpRequestFactory direct;
    private final ClientHttpRequestFactory proxied;

    /** An accepted (2xx) answer: the start of its body, and its headers by lower-case name. */
    public record Answer(int status, Map<String, String> headers, String body) {
        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    @Autowired
    public OutboundHttp(BaobabNotificationProperties properties) {
        this(properties, SystemDefaultDnsResolver.INSTANCE);
    }

    OutboundHttp(BaobabNotificationProperties properties, DnsResolver lookup) {
        this.properties = properties;
        this.lookup = lookup;
        this.filter = properties.getHttp().isAllowPrivateAddresses() ? InetAddressFilter.all() : InetAddressFilter.externalAddresses();
        this.direct = client(null, filter);
        // The connection goes to the proxy, which is usually a private address itself.
        this.proxied = client(new SystemDefaultRoutePlanner(null), InetAddressFilter.all());
    }

    private ClientHttpRequestFactory client(HttpRoutePlanner route, InetAddressFilter addresses) {
        return ClientHttpRequestFactoryBuilder.httpComponents()
                .withDnsResolver(lookup)
                .withConnectionManagerCustomizer(connections -> connections
                        .setConnectionFactory(ManagedHttpClientConnectionFactory.builder()
                                .http1Config(Http1Config.custom().setMaxLineLength(16 * 1024).setMaxHeaderCount(200).build()).build())
                        .setMaxConnPerRoute(50).setMaxConnTotal(200))
                .withHttpClientCustomizer(client -> client.setRoutePlanner(route)
                        .setConnectionReuseStrategy((request, response, context) -> false)
                        .disableAutomaticRetries().disableCookieManagement().disableAuthCaching().disableContentCompression())
                .build(HttpClientSettings.defaults().withTimeouts(timeout(), timeout()).withRedirects(HttpRedirects.DONT_FOLLOW)
                        .withInetAddressFilter(addresses));
    }

    public Duration timeout() {
        return Duration.ofSeconds(properties.getHttp().getTimeoutSeconds());
    }

    @PreDestroy
    void close() throws Exception {
        for (ClientHttpRequestFactory client : new ClientHttpRequestFactory[]{direct, proxied}) {
            if (client instanceof DisposableBean closeable) closeable.destroy();
        }
    }

    /**
     * Refuses a host that resolves to a private or local address, unless the site allows those. For connections that
     * are not HTTP, such as SMTP; HTTP calls are checked by the connection itself.
     */
    public void requirePublicHost(String host) {
        if (host == null || host.isBlank()) return;
        InetAddress[] addresses;
        try {
            addresses = lookup.resolve(host.trim());
        } catch (UnknownHostException unknown) {
            return; // the connection itself reports a host that cannot be found
        }
        for (InetAddress address : addresses) {
            if (!filter.matches(address))
                throw new BaobabNotificationException(Reason.REJECTED, host + " is a private or local address, which this site does not allow.");
        }
    }

    /** An http(s) destination; its address is checked when the call is made. */
    public URI destination(String value) {
        URI url;
        try {
            url = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new BaobabNotificationException(Reason.INVALID_SETTINGS, "The url is not a valid URL.");
        }
        if (url.getScheme() == null || !(url.getScheme().equalsIgnoreCase("https") || url.getScheme().equalsIgnoreCase("http"))
                || url.getHost() == null)
            throw new BaobabNotificationException(Reason.INVALID_SETTINGS, "The url must start with https:// or http://.");
        return url;
    }

    /** Sends and returns the answer when it is 2xx; a 4xx other than 408 and 429 is final, anything else is retried. */
    public Answer send(String method, URI url, Map<String, String> headers, String body) {
        headers.forEach(OutboundHttp::checkHeader);
        BoundedHttp.Answer received;
        try {
            boolean throughProxy = throughProxy(url);
            // A proxy looks the host up itself, so all we can do is check it first.
            if (throughProxy && Arrays.stream(lookup.resolve(url.getHost())).noneMatch(filter::matches))
                throw privateAddress(url, null);
            received = BoundedHttp.exchange(throughProxy ? proxied : direct, method, url, headers,
                    body.getBytes(StandardCharsets.UTF_8), MAX_ANSWER_BYTES, timeout().multipliedBy(2));
        } catch (FilteredHostException refused) {
            throw privateAddress(url, refused);
        } catch (IOException | IllegalStateException unreachable) {
            throw new BaobabNotificationException(Reason.SEND_FAILED, url.getHost()
                    + (unreachable instanceof HttpTimeoutException ? " took too long to answer."
                    : unreachable instanceof UnknownHostException ? " was not found."
                    : " could not be reached: " + unreachable.getMessage()), unreachable);
        }
        Answer answer = new Answer(received.status(), received.headers(), received.text());
        int status = answer.status();
        if (status >= 200 && status < 300) return answer;
        boolean final4xx = status >= 400 && status < 500 && status != 408 && status != 429;
        String detail = answer.body().strip();
        if (detail.length() > 300) detail = detail.substring(0, 299) + "…";
        throw new BaobabNotificationException(final4xx ? Reason.REJECTED : Reason.SEND_FAILED,
                url.getHost() + " answered HTTP " + status + (detail.isEmpty() ? "." : ": " + detail));
    }

    private static boolean throughProxy(URI url) {
        ProxySelector selector = ProxySelector.getDefault();
        return selector != null && selector.select(url).stream().findFirst().filter(proxy -> proxy.type() == Proxy.Type.HTTP).isPresent();
    }

    private static void checkHeader(String name, String value) {
        if (!name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+") || value.chars().anyMatch(c -> c < 32 && c != '\t' || c == 127))
            throw new BaobabNotificationException(Reason.INVALID_SETTINGS, "Header " + name.strip() + " is not valid.");
        if (RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT)))
            throw new BaobabNotificationException(Reason.INVALID_SETTINGS, "Header " + name + " cannot be set on a channel.");
    }

    private static BaobabNotificationException privateAddress(URI url, Throwable cause) {
        return new BaobabNotificationException(Reason.REJECTED,
                url.getHost() + " is a private or local address, which this site does not allow.", cause);
    }
}
