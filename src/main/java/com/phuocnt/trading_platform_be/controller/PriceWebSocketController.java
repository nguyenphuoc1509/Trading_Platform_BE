package com.phuocnt.trading_platform_be.controller;

import com.phuocnt.trading_platform_be.dto.ws.PriceMessage;
import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.exception.ApiException;
import com.phuocnt.trading_platform_be.service.CoinService;
import com.phuocnt.trading_platform_be.service.PricePublisher;
import com.phuocnt.trading_platform_be.service.PriceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
@Slf4j
public class PriceWebSocketController {

    private final CoinService coinService;
    private final PriceService priceService;
    private final PricePublisher pricePublisher;

    // Replies only to the client that asked, on /user/queue/prices
    @MessageMapping("/subscribe/{coinId}")
    @SendToUser(destinations = "/queue/prices", broadcast = false)
    public PriceMessage subscribeCoin(@DestinationVariable String coinId) {
        Coin coin = coinService.findCoinById(coinId);
        return pricePublisher.toPriceMessage(coin, priceService.getDisplayPrice(coin));
    }

    @MessageExceptionHandler(ApiException.class)
    public void handleApiException(ApiException e) {
        log.warn("[WebSocket] Price request failed: {}", e.getMessage());
    }
}
