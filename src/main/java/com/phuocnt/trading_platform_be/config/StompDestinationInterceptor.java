package com.phuocnt.trading_platform_be.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * The endpoints are public, so clients may only call our handlers and listen.
 * Without this a client could SEND to /topic/prices and show fake prices to everyone.
 */
@Slf4j
public class StompDestinationInterceptor implements ChannelInterceptor {

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());

        boolean allowed = true;
        if (type == SimpMessageType.MESSAGE) {
            allowed = destination != null && destination.startsWith("/app/");
        } else if (type == SimpMessageType.SUBSCRIBE) {
            allowed = destination != null
                    && (destination.startsWith("/topic/") || destination.startsWith("/user/queue/"));
        }

        if (!allowed) {
            log.warn("[WebSocket] Dropped {} to {}", type, destination);
            return null;
        }
        return message;
    }
}
