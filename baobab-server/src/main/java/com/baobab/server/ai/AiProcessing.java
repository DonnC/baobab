package com.baobab.server.ai;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Where the assistant's model runs, for telling people where their questions and the records it reads are sent:
 * {@code "network"} for a model on the organization's own network (a private or local address), {@code "outside"} for
 * an AI service on the internet. Only the kind is shown, never the address, provider account or key.
 */
final class AiProcessing {
    private AiProcessing() {
    }

    static String of(AiConfig config) {
        return local(config.baseUrl()) ? "network" : "outside";
    }

    static boolean local(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) return false;
        String host;
        try {
            host = URI.create(baseUrl.strip()).getHost();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        if (host.equals("localhost") || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan")) return true;
        // Only literal addresses are judged, so no name is looked up here.
        if (!host.matches("[0-9.]+") && !host.contains(":")) return false;
        try {
            InetAddress address = InetAddress.getByName(host);
            return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || (address.getAddress().length == 16 && (address.getAddress()[0] & 0xfe) == 0xfc);
        } catch (UnknownHostException notAnAddress) {
            return false;
        }
    }
}
