package com.phuocnt.trading_platform_be.mapper;

import com.phuocnt.trading_platform_be.dto.response.OrderResponse;
import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.entity.Order;
import com.phuocnt.trading_platform_be.enums.OrderStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

import static com.phuocnt.trading_platform_be.mapper.MapperUtils.*;

public class OrderMapper {

    public static OrderResponse toOrderResponse(Order order) {
        Coin coin = order.getCoin();

        String symbol = coin != null ? coin.getSymbol().toUpperCase() + "-USDT" : null;

        BigDecimal displayPrice = getDisplayPrice(order);
        String totalValue = null;
        if (displayPrice != null && order.getQuantity() != null) {
            totalValue = fmt4(displayPrice.multiply(order.getQuantity()));
        }

        return OrderResponse.builder()
                .orderId(String.valueOf(order.getId()))
                .symbol(symbol)
                .coinName(coin != null ? coin.getName() : null)
                .coinImage(coin != null ? coin.getImage() : null)
                .quantity(fmt8(order.getQuantity()))
                .price(fmtPrice(order.getPrice()))
                .executedPrice(isExecuted(order) ? fmtPrice(order.getExecutedPrice()) : null)
                .totalValue(totalValue)
                .side(order.getType())
                .orderType(order.getMode())
                .status(order.getStatus())
                .createdAt(toMillis(order.getCreatedAt()))
                .executedAt(toMillis(order.getExecutedAt()))
                .build();
    }

    private static BigDecimal getDisplayPrice(Order order) {
        if (isExecuted(order)) {
            return order.getExecutedPrice();
        }
        return order.getPrice();
    }

    private static boolean isExecuted(Order order) {
        return order.getStatus() == OrderStatus.SUCCESS
                && order.getExecutedPrice() != null
                && order.getExecutedPrice().compareTo(BigDecimal.ZERO) > 0;
    }

    public static List<OrderResponse> toOrderResponseList(List<Order> orders) {
        return orders.stream().map(OrderMapper::toOrderResponse).collect(Collectors.toList());
    }
}
