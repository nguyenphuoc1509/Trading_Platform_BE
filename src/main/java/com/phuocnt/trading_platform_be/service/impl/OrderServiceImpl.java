package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.dto.request.OrderRequest;
import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.entity.Order;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.enums.OrderMode;
import com.phuocnt.trading_platform_be.enums.OrderStatus;
import com.phuocnt.trading_platform_be.enums.OrderType;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.repository.OrderRepository;
import com.phuocnt.trading_platform_be.service.CoinService;
import com.phuocnt.trading_platform_be.service.OrderExecutionService;
import com.phuocnt.trading_platform_be.service.OrderService;
import com.phuocnt.trading_platform_be.service.PriceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private static final int MAX_PAGE_SIZE = 200;

    private final CoinService coinService;
    private final PriceService priceService;
    private final OrderRepository orderRepository;
    private final OrderExecutionService orderExecutionService;

    // ENTRY POINT
    // Not transactional on purpose: the price may need a network call, which must
    // not happen while database locks are held.
    @Override
    public Order placeOrder(User user, OrderRequest req, OrderType type) {
        Coin coin = coinService.findCoinById(req.getCoinId());

        if (req.getMode() == OrderMode.MARKET) {
            BigDecimal price = priceService.requireFreshPrice(coin);
            return orderExecutionService.executeMarketOrder(user, coin, req.getQuantity(), type, price);
        }

        if (req.getLimitPrice() == null || req.getLimitPrice().signum() <= 0) {
            throw new BadRequestException("Limit price must be positive");
        }
        return orderExecutionService.placeLimitOrder(user, coin, req.getQuantity(), req.getLimitPrice(), type);
    }

    @Override
    public Order cancelOrder(User user, Long orderId) {
        return orderExecutionService.cancelOrder(user, orderId);
    }

    @Override
    public List<Order> getOrdersByUser(User user, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE);
        }
        return orderRepository.findByUserOrderByCreatedAtDescIdDesc(user, PageRequest.of(page, size));
    }

    @Override
    public List<Order> getPendingOrders(User user) {
        return orderRepository.findByUserAndStatusOrderByCreatedAtDesc(user, OrderStatus.PENDING);
    }

    // EXECUTE LIMIT ORDER EVERY 30 SECONDS
    // Each order runs in its own transaction, so one bad order cannot block the others.
    @Override
    public void executePendingLimitOrder() {
        List<Order> pendingOrders = orderRepository.findByStatusAndMode(OrderStatus.PENDING, OrderMode.LIMIT);
        if (pendingOrders.isEmpty()) return;

        log.info("Checking {} pending limit orders...", pendingOrders.size());
        Map<String, BigDecimal> prices = priceService.getFreshPrices(
                pendingOrders.stream().map(Order::getCoin).toList());

        for (Order order : pendingOrders) {
            BigDecimal price = prices.get(order.getCoin().getId());
            if (price == null) continue; // no trustworthy price: try again next run
            executeOrFail(order.getId(), price);
        }
    }

    private void executeOrFail(Long orderId, BigDecimal price) {
        try {
            orderExecutionService.executeLimitOrder(orderId, price);
        } catch (TransientDataAccessException e) {
            log.warn("Order {} hit a temporary database error, will retry: {}", orderId, e.getMessage());
        } catch (Exception e) {
            log.error("Error processing order {}", orderId, e);
            try {
                orderExecutionService.failOrder(orderId, e.getMessage());
            } catch (Exception releaseError) {
                log.error("Could not release order {}, it stays PENDING", orderId, releaseError);
            }
        }
    }
}
