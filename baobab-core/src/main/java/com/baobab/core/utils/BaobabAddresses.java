package com.baobab.core.utils;

import com.baobab.core.exception.BaobabValidationException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Whether an address is on a private network, for code that calls a URL someone else chose: a server must not be
 * turned into a way to reach its own network (loopback, private ranges, link-local, unique-local IPv6, the cloud
 * metadata address). Apps can use it for their own outgoing calls.
 * <pre>{@code
 * BaobabAddresses.requirePublic(URI.create(url));   // refuses http://10.0.0.5/, http://localhost/, http://169.254.169.254/
 * }</pre>
 */
public final class BaobabAddresses {
    private BaobabAddresses() {
    }

    /** True for loopback, any-local, private, link-local, multicast and unique-local (fc00::/7) addresses. */
    public static boolean isPrivate(InetAddress address) {
        byte[] raw = address.getAddress();
        return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isSiteLocalAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()
                || (raw.length == 16 && (raw[0] & 0xfe) == 0xfc)
                // 100.64.0.0/10, shared address space used inside carrier and cloud networks.
                || (raw.length == 4 && (raw[0] & 0xff) == 100 && (raw[1] & 0xc0) == 64);
    }

    /**
     * Refuses a URL that is not http or https, or whose host is, or resolves to, a private address. Every address the
     * name resolves to is checked, so a name with one public and one private address is refused.
     */
    public static void requirePublic(URI url) {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https"))
            throw new BaobabValidationException("Only http and https addresses can be fetched, not " + url + ".");
        String host = url.getHost();
        if (host == null || host.isBlank()) throw new BaobabValidationException("The address " + url + " has no host.");
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (isPrivate(address))
                    throw new BaobabValidationException("The address " + url + " is on a private network, which is not fetched.");
            }
        } catch (UnknownHostException unknown) {
            throw new BaobabValidationException("The host " + host + " was not found.");
        }
    }
}
