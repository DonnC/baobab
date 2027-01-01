package com.baobab.server.config;

import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthenticationLoggingTest {
    @Test void consumedLoginBodyIsRedacted() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(BaobabRequestLoggingFilter.class);
        var previousLevel = logger.getLevel();
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        logger.setLevel(Level.INFO);
        try {
            var properties = new BaobabRequestLoggingProperties();
            properties.setEnabled(true);
            var resolver = mock(BaobabLogOriginResolver.class);
            when(resolver.resolve(anyString())).thenReturn("core");
            for (String path : new String[]{"/api/auth/login", "/business/api/auth/login", "/api/document/User"}) {
                var request = new MockHttpServletRequest("POST", path);
                request.setContent("{\"username\":\"alice\",\"password\":\"never-print-this-password\"}".getBytes(StandardCharsets.UTF_8));
                new BaobabRequestLoggingFilter(properties, resolver).doFilter(request, new MockHttpServletResponse(),
                        (req, response) -> req.getInputStream().readAllBytes());
            }
            String messages = events.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));
            assertEquals(3, events.list.stream().filter(event -> event.getFormattedMessage().contains("[REQUEST BODY OMITTED]")).count());
            assertFalse(messages.contains("never-print-this-password"));
        } finally {
            logger.detachAppender(events);
            events.stop();
            logger.setLevel(previousLevel);
        }
    }
}
