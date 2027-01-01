package com.baobab.server.realtime;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.Optional;

/**
 * Who may connect to realtime, what they may subscribe to, and which messages reach them.
 *
 * <p>The handshake is an ordinary authenticated request, so the session cookie, a Bearer token or a
 * machine client identify the connection; anonymous connections are refused. A connection belongs
 * to its user's tenant and may subscribe only to its own user queues and that tenant's topics.
 * Clients never publish: there are no server-side handlers, and a client sending straight to a
 * broker destination could otherwise put words in the server's mouth. Document events are
 * delivered only to users who may read that document type.</p>
 */
public class BaobabRealtimeSecurity {

    /** Set on document events by the publisher, so delivery can check read permission without parsing them. */
    public static final String DOCUMENT_TYPE_HEADER = "baobab-document-type";
    static final String TENANT = "baobab.tenant";
    static final String ACTOR = "baobab.actor";
    static final String IDENTITY = "baobab.identity";
    private static final String TENANT_TOPICS = "/topic/tenant/";
    private static final String USER_DESTINATIONS = "/user/";

    private final BaobabSecurityService security;
    /** Connections by session id: outbound messages carry the session id but not its attributes. */
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    public BaobabRealtimeSecurity(BaobabSecurityService security) {
        this.security = security;
    }

    /** Records the authenticated caller on the socket session, or refuses the connection. */
    public HandshakeInterceptor handshake() {
        return new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler handler, Map<String, Object> attributes) {
                Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
                Optional<TenantExecution> execution = TenantContext.current();
                if (authentication == null || !authentication.isAuthenticated() || execution.isEmpty()
                        || "anonymous".equals(execution.get().userId())) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
                attributes.put(TENANT, execution.get().tenantId());
                attributes.put(ACTOR, execution.get().userId());
                if (authentication.getPrincipal() instanceof BaobabAuthenticatedUser identity) {
                    attributes.put(IDENTITY, identity);
                }
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Exception exception) {
            }
        };
    }

    /** Refuses subscriptions outside the connection's own user and tenant, and every client send. */
    public ChannelInterceptor inbound() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.wrap(message);
                SimpMessageType type = headers.getMessageType();
                if (type == SimpMessageType.CONNECT && headers.getSessionId() != null) {
                    String tenant = attribute(headers, TENANT);
                    if (tenant == null) {
                        throw new MessageDeliveryException("Connection refused: not signed in");
                    }
                    Map<String, Object> session = headers.getSessionAttributes();
                    connections.put(headers.getSessionId(), new Connection(tenant, attribute(headers, ACTOR),
                            session.get(IDENTITY) instanceof BaobabAuthenticatedUser identity ? identity : null));
                } else if (type == SimpMessageType.DISCONNECT && headers.getSessionId() != null) {
                    connections.remove(headers.getSessionId());
                } else if (type == SimpMessageType.SUBSCRIBE) {
                    String tenant = attribute(headers, TENANT);
                    String destination = headers.getDestination();
                    if (tenant == null || !allowedSubscription(destination, tenant)) {
                        throw new MessageDeliveryException("Subscription refused: " + destination);
                    }
                } else if (type == SimpMessageType.MESSAGE) {
                    throw new MessageDeliveryException("Clients cannot publish realtime messages");
                }
                return message;
            }
        };
    }

    /** Drops document events the receiving user may not read. */
    public ChannelInterceptor outbound() {
        return new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.wrap(message);
                if (headers.getMessageType() != SimpMessageType.MESSAGE) {
                    return message;
                }
                Object documentType = headers.getFirstNativeHeader(DOCUMENT_TYPE_HEADER);
                if (documentType == null) {
                    documentType = headers.getHeader(DOCUMENT_TYPE_HEADER);
                }
                if (documentType == null) {
                    return message;
                }
                return mayRead(headers, documentType.toString()) ? message : null;
            }
        };
    }

    static boolean allowedSubscription(String destination, String tenant) {
        if (destination == null || destination.contains("..")) {
            return false;
        }
        return destination.startsWith(USER_DESTINATIONS) || destination.startsWith(TENANT_TOPICS + tenant + "/");
    }

    private boolean mayRead(SimpMessageHeaderAccessor headers, String documentType) {
        Connection connection = headers.getSessionId() == null ? null : connections.get(headers.getSessionId());
        if (connection == null) {
            return false;
        }
        // Resolved through the permission cache, so a changed grant or a disabled user applies at once.
        BaobabSecuritySnapshot snapshot = connection.identity() != null
                ? security.resolveAuthenticatedUserSnapshot(connection.identity())
                : security.resolveSnapshot(connection.tenant(), connection.actor(), false);
        return BaobabSecurityService.isActiveUser(snapshot) && snapshot.canAccessDocument(documentType, "READ");
    }

    private record Connection(String tenant, String actor, BaobabAuthenticatedUser identity) {
    }

    private static String attribute(SimpMessageHeaderAccessor headers, String name) {
        Map<String, Object> session = headers.getSessionAttributes();
        Object value = session == null ? null : session.get(name);
        return value == null ? null : value.toString();
    }
}
