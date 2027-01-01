package com.baobab.cli;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Whether the Redis the local server would use answers, so {@code baobab up} works without one. */
final class LocalRedis {

    enum State { READY, NEEDS_PASSWORD, ABSENT }

    private static final int WAIT_MILLIS = 500;

    private LocalRedis() {
    }

    /**
     * {@code READY} when Redis answers a PING, when the address carries a password (the server signs in itself), or when
     * the developer set {@code baobab.redis.enabled} themselves, in the environment or in {@code .baobab/local.properties}.
     */
    static State state(LocalSettings settings) {
        if (settings.has("baobab.redis.enabled", "BAOBAB_REDIS_ENABLED")) return State.READY;
        try {
            URI uri = URI.create(url(settings));
            if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) return State.READY;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(uri.getHost(), port(uri)), WAIT_MILLIS);
                socket.setSoTimeout(WAIT_MILLIS);
                socket.getOutputStream().write("PING\r\n".getBytes(StandardCharsets.US_ASCII));
                String reply = firstLine(socket.getInputStream());
                if (reply.startsWith("+PONG")) return State.READY;
                return reply.contains("NOAUTH") ? State.NEEDS_PASSWORD : State.ABSENT;
            }
        } catch (Exception unreachable) {
            return State.ABSENT;
        }
    }

    static String address(LocalSettings settings) {
        URI uri = URI.create(url(settings));
        return uri.getHost() + ":" + port(uri);
    }

    private static String firstLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = in.read(); c != -1 && c != '\n' && line.length() < 200; c = in.read()) line.append((char) c);
        return line.toString();
    }

    private static int port(URI uri) {
        return uri.getPort() > 0 ? uri.getPort() : 6379;
    }

    private static String url(LocalSettings settings) {
        return settings.get("baobab.redis.url", "BAOBAB_REDIS_URL", "redis://127.0.0.1:6379");
    }
}
