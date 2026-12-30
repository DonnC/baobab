package com.baobab.server.shared;

import com.baobab.core.siteevent.SiteEventTransport;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/** Site events over Redis publish and subscribe, on one channel per site. */
public final class RedisSiteEventTransport implements SiteEventTransport {

    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer listeners;
    private final String channel;

    public RedisSiteEventTransport(StringRedisTemplate redis, RedisMessageListenerContainer listeners, String keyPrefix) {
        this.redis = redis;
        this.listeners = listeners;
        this.channel = keyPrefix + ":site-events";
    }

    @Override
    public void send(String message) {
        redis.convertAndSend(channel, message);
    }

    @Override
    public void receive(Consumer<String> receiver) {
        listeners.addMessageListener((message, pattern) -> receiver.accept(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(channel));
    }

    @Override
    public boolean sharedBetweenServers() {
        return true;
    }
}
