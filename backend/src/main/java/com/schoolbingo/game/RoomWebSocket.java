package com.schoolbingo.game;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import static com.schoolbingo.game.RoomController.ROOM_TOPIC_PREFIX;
import static com.schoolbingo.game.RoomService.bearerToken;

@Configuration
@EnableWebSocketMessageBroker
class RoomWebSocket implements WebSocketMessageBrokerConfigurer {
    private final RoomService rooms;

    RoomWebSocket(RoomService rooms) {
        this.rooms = rooms;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker(ROOM_TOPIC_PREFIX);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (headers != null && headers.getCommand() == StompCommand.SUBSCRIBE) {
                    authorizeSubscription(headers);
                }
                if (headers != null && headers.getCommand() == StompCommand.SEND) {
                    throw new MessageDeliveryException("Send game actions through the room API.");
                }
                return message;
            }
        });
    }

    private void authorizeSubscription(StompHeaderAccessor headers) {
        String destination = headers.getDestination();
        if (destination == null || !destination.startsWith(ROOM_TOPIC_PREFIX)) {
            throw new MessageDeliveryException("Join a room to subscribe to its updates.");
        }
        String code = destination.substring(ROOM_TOPIC_PREFIX.length());
        if (!code.matches("[A-Z0-9]{6,7}")) {
            throw new MessageDeliveryException("Join a room to subscribe to its updates.");
        }
        try {
            String token = bearerToken(headers.getFirstNativeHeader(HttpHeaders.AUTHORIZATION));
            rooms.find(code).requireMembership(token);
        } catch (ResponseStatusException error) {
            throw new MessageDeliveryException("Join a room to subscribe to its updates.");
        }
    }
}
