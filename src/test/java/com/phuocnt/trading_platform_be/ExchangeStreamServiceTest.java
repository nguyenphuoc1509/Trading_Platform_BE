package com.phuocnt.trading_platform_be;

import com.phuocnt.trading_platform_be.dto.ws.PriceMessage;
import com.phuocnt.trading_platform_be.service.CoinCacheService;
import com.phuocnt.trading_platform_be.service.ExchangeStreamService;
import com.phuocnt.trading_platform_be.service.PricePublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ExchangeStreamServiceTest {

    @Mock private CoinCacheService coinCacheService;
    @Mock private PricePublisher pricePublisher;
    @InjectMocks private ExchangeStreamService exchangeStreamService;

    @Test
    void ticker_sendsBothTheCoinVolumeAndItsUsdtValue() {
        JsonNode ticker = new ObjectMapper().readTree(
                """
                {"s": "BTCUSDT", "c": "50000", "o": "49000", "h": "51000", "l": "48000",
                 "v": "20000", "q": "1000000000", "P": "2.04"}
                """);

        ReflectionTestUtils.invokeMethod(exchangeStreamService, "handleTicker", ticker);

        ArgumentCaptor<PriceMessage> message = ArgumentCaptor.forClass(PriceMessage.class);
        verify(pricePublisher).broadcast(message.capture());
        assertThat(message.getValue().getVolume24h()).isEqualTo("20000");
        assertThat(message.getValue().getQuoteVolume24h()).isEqualTo("1000000000");
    }
}
