## Milestone 18: Real-time Notifications (WebSockets)

As an ERP grows, users need instant feedback (e.g., "Your report has finished," "You have a new approval request").

### 1. The Infrastructure

We use **STOMP over WebSockets**. This allows the server to "push" messages to specific users or "broadcast" to everyone in a tenant.

```java
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        config.enableSimpleBroker("/topic", "/queue"); // Outbound
        config.setApplicationDestinationPrefixes("/app"); // Inbound
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/baobab-ws").setAllowedOrigins("*").withSockJS();
    }
}

```

### 2. Sending a Notification from Backend

Whenever a significant event happens (like a high-value invoice being created), you can trigger a notification.

```java
@Service
public class NotificationService {

    @Autowired private SimpMessagingTemplate messaging;

    public void send(String userId, String message, String actionUrl) {
        Map<String, String> payload = Map.of(
            "message", message,
            "url", actionUrl,
            "timestamp", LocalDateTime.now().toString()
        );
        // Sends only to the specific user's session
        messaging.convertAndSendToUser(userId, "/queue/notifications", payload);
    }
}

```

### 3. Frontend Listener
> Showing a React exampele but will be using Angular

The Desk UI stays connected to this socket. When a message arrives, it triggers a **Shadcn/UI Toast**.

```javascript
// src/hooks/useNotifications.js
import { Client } from '@stomp/stompjs';

export const useNotifications = (userId) => {
  useEffect(() => {
    const client = new Client({
      brokerURL: 'ws://localhost:8080/baobab-ws',
      onConnect: () => {
        client.subscribe(`/user/${userId}/queue/notifications`, (msg) => {
          const data = JSON.parse(msg.body);
          toast.success(data.message, {
            description: "Click to view",
            action: { label: "View", onClick: () => navigate(data.url) }
          });
        });
      }
    });
    client.activate();
  }, [userId]);
};

```

---

## Milestone Status Check

| Milestone | Action | Status |
| --- | --- | --- |
| **17. RMI** | `@BaobabExpose` + Dispatcher | **COMPLETE** |
| **18. Notifications** | WebSockets + STOMP | **COMPLETE** |
| **19. UI Engine** | React Dynamic Form + JS Bridge | **NEXT** |

### Moving to Milestone 19: The React "Desk" UI Engine

This is the "Face" of Baobab. We will look at how the `FormRenderer` dynamically creates the UI from the JSON metadata and how it executes the custom `.js` scripts for events like `refresh` or `validate`.

**Ready to see how the React Frontend handles the dynamic metadata rendering?**
