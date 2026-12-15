package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.exception.BaobabNotificationException.Reason;
import jakarta.annotation.PreDestroy;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.impl.routing.SystemDefaultRoutePlanner;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * HTTP for notification channels: webhooks and HTTP gateways. A host is looked up once and the call goes to the very
 * address that was checked; private, loopback and link-local ones are refused unless the site allows them. Redirects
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
    private final CloseableHttpClient direct;
    private final CloseableHttpClient proxied;
    private final ScheduledExecutorService deadlines;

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
        this.direct = client(new DnsResolver() {
            @Override public InetAddress[] resolve(String host) throws UnknownHostException { return allowedAddresses(host); }
            @Override public String resolveCanonicalHostname(String host) { return host; }
        }).build();
        this.proxied = client(lookup).setRoutePlanner(new SystemDefaultRoutePlanner(null)).build();
        this.deadlines = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(work -> {
            Thread thread = new Thread(work, "baobab-outbound-http-deadline");
            thread.setDaemon(true);
            return thread;
        });
    }

    private HttpClientBuilder client(DnsResolver resolver) {
        Timeout timeout = Timeout.of(timeout());
        return HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(resolver)
                        .setConnectionFactory(ManagedHttpClientConnectionFactory.builder()
                                .http1Config(Http1Config.custom().setMaxLineLength(16 * 1024).setMaxHeaderCount(200).build()).build())
                        .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(timeout).setSocketTimeout(timeout).build())
                        .setMaxConnPerRoute(50).setMaxConnTotal(200).build())
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(timeout).setConnectionRequestTimeout(timeout).build())
                .setConnectionReuseStrategy((request, response, context) -> false)
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching()
                .disableContentCompression();
    }

    public Duration timeout() {
        return Duration.ofSeconds(properties.getHttp().getTimeoutSeconds());
    }

    @PreDestroy
    void close() throws IOException {
        deadlines.shutdownNow();
        direct.close();
        proxied.close();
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
        HttpUriRequestBase request = new HttpUriRequestBase(method, url);
        headers.forEach((name, value) -> {
            checkHeader(name, value);
            request.setHeader(name, value);
        });
        // The caller's Content-Type header stands; the entity only carries the bytes.
        request.setEntity(new StringEntity(body, ContentType.create("text/plain", StandardCharsets.UTF_8)));

        AtomicBoolean late = new AtomicBoolean();
        ScheduledFuture<?> deadline = deadlines.schedule(() -> {
            late.set(true);
            request.abort();
        }, timeout().toMillis() * 2, TimeUnit.MILLISECONDS);
        Answer answer;
        try {
            answer = exchange(request, url);
        } catch (IOException | IllegalStateException unreachable) {
            throw new BaobabNotificationException(Reason.SEND_FAILED, url.getHost() + (late.get() ? " took too long to answer."
                    : unreachable instanceof UnknownHostException ? " was not found."
                    : " could not be reached: " + unreachable.getMessage()), unreachable);
        } finally {
            deadline.cancel(false);
        }
        int status = answer.status();
        if (status >= 200 && status < 300) return answer;
        boolean final4xx = status >= 400 && status < 500 && status != 408 && status != 429;
        String detail = answer.body().strip();
        if (detail.length() > 300) detail = detail.substring(0, 299) + "…";
        throw new BaobabNotificationException(final4xx ? Reason.REJECTED : Reason.SEND_FAILED,
                url.getHost() + " answered HTTP " + status + (detail.isEmpty() ? "." : ": " + detail));
    }

    private Answer exchange(HttpUriRequestBase request, URI url) throws IOException {
        boolean throughProxy = throughProxy(url);
        // A proxy looks the host up itself, so all we can do is check it first.
        if (throughProxy) allowedAddresses(url.getHost());
        ClassicHttpResponse response = (throughProxy ? proxied : direct).executeOpen(null, request, null);
        boolean whole = false;
        try {
            Map<String, String> headers = new HashMap<>();
            for (Header header : response.getHeaders()) headers.putIfAbsent(header.getName().toLowerCase(Locale.ROOT), header.getValue());
            HttpEntity entity = response.getEntity();
            byte[] bytes = entity == null ? new byte[0] : entity.getContent().readNBytes(MAX_ANSWER_BYTES);
            whole = bytes.length < MAX_ANSWER_BYTES;
            return new Answer(response.getCode(), headers, new String(bytes, charset(entity)));
        } finally {
            // Closing would otherwise read what is left of a long answer.
            if (!whole) request.abort();
            try {
                response.close();
            } catch (IOException alreadyClosed) {
                // The answer is complete, or its own failure is on its way to the caller.
            }
        }
    }

    private static Charset charset(HttpEntity entity) {
        ContentType type = entity == null ? null : ContentType.parseLenient(entity.getContentType());
        return type == null ? StandardCharsets.UTF_8 : type.getCharset(StandardCharsets.UTF_8);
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

    private InetAddress[] allowedAddresses(String host) throws UnknownHostException {
        InetAddress[] addresses = lookup.resolve(host);
        if (!properties.getHttp().isAllowPrivateAddresses()) {
            for (InetAddress address : addresses) {
                if (privateAddress(address))
                    throw new BaobabNotificationException(Reason.REJECTED,
                            host + " is a private or local address, which this site does not allow.");
            }
        }
        return addresses;
    }

    static boolean privateAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return true;
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) return (bytes[0] & 0xfe) == 0xfc;           // fc00::/7 unique local
        int first = bytes[0] & 0xff;
        return first == 0 || first >= 240 || first == 100 && (bytes[1] & 0xc0) == 64;    // this network, reserved, 100.64.0.0/10 shared
    }
}
