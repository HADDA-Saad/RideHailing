package com.ridehailing.location.config;

import com.ridehailing.auth.security.SessionValidation;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.scheduling.annotation.*;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.messaging.access.intercept.MessageMatcherDelegatingAuthorizationManager;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;
import org.springframework.web.socket.config.annotation.*;

@Configuration
@EnableWebSocketMessageBroker
@EnableWebSocketSecurity
@EnableScheduling
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {
    private final String origin;
    private final SessionValidation validation;
    private final Map<String, WebSocketSession> connections = new ConcurrentHashMap<>();

    public WebSocketConfig(@Value("${quickride.origin}") String origin, SessionValidation validation) {
        this.origin = origin;
        this.validation = validation;
    }

    @Bean
    AuthorizationManager<Message<?>> messageAuthorizationManager(MessageMatcherDelegatingAuthorizationManager.Builder messages) {
        return messages.simpTypeMatchers(SimpMessageType.CONNECT).hasAnyRole("RIDER", "DRIVER")
                .simpSubscribeDestMatchers("/user/queue/driver-location").hasAnyRole("RIDER", "DRIVER")
                .simpTypeMatchers(SimpMessageType.HEARTBEAT, SimpMessageType.DISCONNECT,
                        SimpMessageType.UNSUBSCRIBE).authenticated().anyMessage().denyAll().build();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        var handshake = new HttpSessionHandshakeInterceptor(java.util.List.of());
        handshake.setCreateSession(false);
        registry.addEndpoint("/ws").setAllowedOrigins(origin).addInterceptors(handshake).withSockJS();
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ExecutorChannelInterceptor() {
            @Override
            public Message<?> beforeHandle(Message<?> message, MessageChannel channel,
                    MessageHandler handler) {
                if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
                    return message;
                }
                String id = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                WebSocketSession socket = id == null ? null : connections.get(id);
                // Check private deliveries after the outbound executor dequeues them.
                return socket != null && valid(socket) ? message : null;
            }
        });
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration transport) {
        transport.addDecoratorFactory(handler -> new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
                connections.put(socket.getId(), socket);
                super.afterConnectionEstablished(socket);
            }

            @Override
            public void handleMessage(WebSocketSession socket, WebSocketMessage<?> message) throws Exception {
                if (valid(socket)) {
                    super.handleMessage(socket, message);
                } else {
                    close(socket);
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) throws Exception {
                connections.remove(socket.getId());
                super.afterConnectionClosed(socket, status);
            }
        });
    }

    @Scheduled(fixedDelay = 1000)
    public void closeInvalidConnections() {
        connections.values().forEach(socket -> {
            if (!valid(socket)) {
                close(socket);
            }
        });
    }

    private boolean valid(WebSocketSession socket) {
        var id = socket.getAttributes().get(HttpSessionHandshakeInterceptor.HTTP_SESSION_ID_ATTR_NAME);
        try {
            return id instanceof String sessionId && validation.usableForSocket(sessionId);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void close(WebSocketSession socket) {
        connections.remove(socket.getId(), socket);
        try {
            socket.close(CloseStatus.POLICY_VIOLATION);
        } catch (IOException ignored) {
            // The connection may already have terminated.
        }
    }
}
