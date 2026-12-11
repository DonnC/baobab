package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * HTTP for notification channels: webhooks and HTTP gateways. Private, loopback and link-local addresses are refused
 * unless the site allows them, redirects are not followed, and answers map to final or retryable failures.
 */
@Component
public class OutboundHttp {
    private final BaobabNotificationProperties properties;
    private final HttpClient client;

    public OutboundHttp(BaobabNotificationProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(properties.getHttp().getTimeoutSeconds())).build();
    }

    public Duration timeout() {
        return Duration.ofSeconds(properties.getHttp().getTimeoutSeconds());
    }

    /** A checked http(s) destination. */
    public URI destination(String value) {
        URI url;
        try {
            url = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "The url is not a valid URL.");
        }
        if (url.getScheme() == null || !(url.getScheme().equalsIgnoreCase("https") || url.getScheme().equalsIgnoreCase("http"))
                || url.getHost() == null)
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS, "The url must start with https:// or http://.");
        if (!properties.getHttp().isAllowPrivateAddresses()) {
            try {
                for (InetAddress address : InetAddress.getAllByName(url.getHost())) {
                    if (privateAddress(address))
                        throw new BaobabNotificationException(BaobabNotificationException.Reason.REJECTED,
                                url.getHost() + " is a private or local address, which this site does not allow.");
                }
            } catch (UnknownHostException unknown) {
                throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED,
                        "Host " + url.getHost() + " was not found.", unknown);
            }
        }
        return url;
    }

    /** Sends and returns the answer when it is 2xx; a 4xx other than 408 and 429 is final, anything else is retried. */
    public HttpResponse<String> send(HttpRequest request) {
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException unreachable) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED,
                    request.uri().getHost() + " could not be reached: " + unreachable.getMessage(), unreachable);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabNotificationException(BaobabNotificationException.Reason.SEND_FAILED, "Sending was interrupted.", interrupted);
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) return response;
        boolean final4xx = status >= 400 && status < 500 && status != 408 && status != 429;
        String detail = response.body() == null ? "" : response.body().strip();
        if (detail.length() > 300) detail = detail.substring(0, 299) + "…";
        throw new BaobabNotificationException(final4xx ? BaobabNotificationException.Reason.REJECTED
                : BaobabNotificationException.Reason.SEND_FAILED,
                request.uri().getHost() + " answered HTTP " + status + (detail.isEmpty() ? "." : ": " + detail));
    }

    static boolean privateAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return true;
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) return (bytes[0] & 0xfe) == 0xfc;           // fc00::/7 unique local
        return (bytes[0] & 0xff) == 100 && (bytes[1] & 0xc0) == 64;                      // 100.64.0.0/10 shared
    }
}
