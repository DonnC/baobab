package com.baobab.server.realtime;

import com.baobab.core.security.BaobabSecurityService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.Arrays;

@Configuration
@EnableWebSocketMessageBroker
public class BaobabWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    private final BaobabRealtimeSecurity realtimeSecurity;
    private final String[] allowedOrigins;

    public BaobabWebSocketConfiguration(BaobabSecurityService security,
            // Same-origin only unless listed, so another site cannot open a socket with a user's cookie.
            @Value("${baobab.realtime.allowed-origins:}") String allowedOrigins) {
        this.realtimeSecurity = new BaobabRealtimeSecurity(security);
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(origin -> !origin.isEmpty()).toArray(String[]::new);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue");
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/baobab-ws")
                .setAllowedOrigins(allowedOrigins)
                .addInterceptors(realtimeSecurity.handshake());
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(realtimeSecurity.inbound());
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(realtimeSecurity.outbound());
    }
}
