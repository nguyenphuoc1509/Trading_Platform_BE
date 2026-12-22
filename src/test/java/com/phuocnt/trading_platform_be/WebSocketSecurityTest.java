package com.phuocnt.trading_platform_be;

import com.phuocnt.trading_platform_be.dto.ws.PriceMessage;
import com.phuocnt.trading_platform_be.service.PricePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WebSocketSecurityTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private PricePublisher pricePublisher;

    @Test
    void clientsReceiveServerPrices_butCannotPublishTheirOwn() throws Exception {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        StompSession victim = connect();
        victim.subscribe("/topic/prices", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add(new String((byte[]) payload, StandardCharsets.UTF_8));
            }
        });
        Thread.sleep(500); // let the subscription register

        connect().send("/topic/prices", "{\"coinId\":\"bitcoin\",\"price\":\"1\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(received.poll(1, TimeUnit.SECONDS)).isNull();

        pricePublisher.broadcast(PriceMessage.builder().coinId("bitcoin").price("65000").build());
        assertThat(received.poll(5, TimeUnit.SECONDS)).contains("65000");
    }

    private StompSession connect() throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        return client.connectAsync("ws://localhost:" + port + "/api/ws-raw", new StompSessionHandlerAdapter() {
        }).get(5, TimeUnit.SECONDS);
    }
}
