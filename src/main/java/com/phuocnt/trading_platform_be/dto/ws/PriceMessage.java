package com.phuocnt.trading_platform_be.dto.ws;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PriceMessage {
    private String type;
    private String coinId;
    private String symbol;
    private String name;

    // Price real time from binance stream
    private String price;
    private String open24h;
    private String high24h;
    private String low24h;
    private String volume24h;       // amount of the coin traded
    private String quoteVolume24h;  // value traded, in USDT
    private String change24h;

    private Long timestamp;
}
