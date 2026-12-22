package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.entity.Order;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.Wallet;
import com.phuocnt.trading_platform_be.enums.OrderMode;
import com.phuocnt.trading_platform_be.enums.OrderStatus;
import com.phuocnt.trading_platform_be.enums.OrderType;
import com.phuocnt.trading_platform_be.enums.TransactionType;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.ConflictException;
import com.phuocnt.trading_platform_be.exception.ForbidenException;
import com.phuocnt.trading_platform_be.exception.NotFoundException;
import com.phuocnt.trading_platform_be.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * Transactional order steps. Each public method is one transaction, which is why this is a
 * separate bean: calling them from inside the same class would bypass {@code @Transactional}.
 *
 * Lock order is always: order row, then wallet row, then portfolio. The wallet lock
 * serializes everything that changes one user's cash or holdings.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderExecutionService {

    private final OrderRepository orderRepository;
    private final WalletService walletService;
    private final PortfolioService portfolioService;

    @Transactional
    public Order executeMarketOrder(User user, Coin coin, BigDecimal quantity, OrderType type, BigDecimal price) {
        BigDecimal totalValue = orderValue(price, quantity);
        walletService.lockWallet(user.getId());

        if (type == OrderType.BUY) {
            // TODO: add trading fee when fee calculation is introduced.
            walletService.debit(user.getId(), totalValue, TransactionType.BUY,
                    "Buy " + formatQty(quantity) + " " + symbol(coin));
            portfolioService.addCoinToPortfolio(user, coin, quantity, price);
        } else {
            portfolioService.removeCoinFromPortfolio(user, coin, quantity);
            walletService.credit(user.getId(), totalValue, TransactionType.SELL,
                    "Sell " + formatQty(quantity) + " " + symbol(coin));
        }

        Order order = newOrder(user, coin, quantity, price, type, OrderMode.MARKET);
        markExecuted(order, price);
        return orderRepository.save(order);
    }

    @Transactional
    public Order placeLimitOrder(User user, Coin coin, BigDecimal quantity, BigDecimal limitPrice, OrderType type) {
        BigDecimal totalValue = orderValue(limitPrice, quantity);
        walletService.lockWallet(user.getId());

        Order order = newOrder(user, coin, quantity, limitPrice, type, OrderMode.LIMIT);
        order.setExecutedPrice(BigDecimal.ZERO);
        order.setStatus(OrderStatus.PENDING);

        if (type == OrderType.BUY) {
            walletService.lockBalance(user.getId(), totalValue, "Lock for limit buy " + symbol(coin));
            order.setLockedAmount(totalValue);
        } else {
            order.setReservedAvgPrice(portfolioService.removeCoinFromPortfolio(user, coin, quantity));
        }
        return orderRepository.save(order);
    }

    @Transactional
    public Order cancelOrder(User user, Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new NotFoundException("Order not found"));

        if (!order.getUser().getId().equals(user.getId())) {
            throw new ForbidenException("You are not authorized to cancel this order");
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new ConflictException("Cannot cancel order with status " + order.getStatus());
        }

        releaseReservation(order, "Cancel " + order.getType() + " limit order #" + orderId);
        order.setStatus(OrderStatus.CANCELLED);
        return orderRepository.save(order);
    }

    /** Fills a pending limit order if the price allows it. Returns whether it was filled. */
    @Transactional
    public boolean executeLimitOrder(Long orderId, BigDecimal price) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        // It may have been cancelled since the scheduler listed it.
        if (order == null || order.getStatus() != OrderStatus.PENDING || !isPriceReached(order, price)) {
            return false;
        }

        User user = order.getUser();
        Coin coin = order.getCoin();
        BigDecimal quantity = order.getQuantity();
        walletService.lockWallet(user.getId());

        if (order.getType() == OrderType.BUY) {
            BigDecimal locked = lockedAmountOf(order);
            BigDecimal refund = locked.subtract(money(price.multiply(quantity)));
            if (refund.signum() < 0) {
                throw new IllegalStateException("Executed price exceeds locked limit buy amount");
            }
            walletService.consumeLockedBalance(user.getId(), locked);
            if (refund.signum() > 0) {
                // Reverses part of the BUY debit recorded when the order was placed.
                walletService.credit(user.getId(), refund, TransactionType.BUY,
                        "Refund from BUY limit order #" + orderId);
            }
            portfolioService.addCoinToPortfolio(user, coin, quantity, price);
        } else {
            walletService.credit(user.getId(), money(price.multiply(quantity)), TransactionType.SELL,
                    "Sell limit " + formatQty(quantity) + " " + symbol(coin));
        }

        markExecuted(order, price);
        orderRepository.save(order);
        log.info("Executed {} limit order {} at price {}", order.getType(), orderId, price);
        return true;
    }

    /** Marks a pending order FAILED and gives back the cash or coins it was holding. */
    @Transactional
    public void failOrder(Long orderId, String reason) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.PENDING) return;

        releaseReservation(order, "Failed " + order.getType() + " limit order #" + orderId);
        order.setStatus(OrderStatus.FAILED);
        orderRepository.save(order);
        log.warn("Order {} marked as FAILED: {}", orderId, reason);
    }

    private void releaseReservation(Order order, String purpose) {
        User user = order.getUser();
        walletService.lockWallet(user.getId());

        if (order.getType() == OrderType.BUY) {
            BigDecimal locked = lockedAmountOf(order);
            if (locked.signum() > 0) {
                walletService.unlockBalance(user.getId(), locked, purpose);
            }
        } else {
            portfolioService.restoreCoinToPortfolio(
                    user, order.getCoin(), order.getQuantity(), order.getReservedAvgPrice());
        }
    }

    private BigDecimal lockedAmountOf(Order order) {
        // Orders placed before lockedAmount existed fall back to the stored price.
        return order.getLockedAmount() != null
                ? order.getLockedAmount()
                : money(order.getPrice().multiply(order.getQuantity()));
    }

    private boolean isPriceReached(Order order, BigDecimal price) {
        int comparison = price.compareTo(order.getPrice());
        return order.getType() == OrderType.BUY ? comparison <= 0 : comparison >= 0;
    }

    private Order newOrder(User user, Coin coin, BigDecimal quantity, BigDecimal price,
                           OrderType type, OrderMode mode) {
        Order order = new Order();
        order.setUser(user);
        order.setCoin(coin);
        order.setQuantity(quantity);
        order.setPrice(price);
        order.setType(type);
        order.setMode(mode);
        return order;
    }

    private void markExecuted(Order order, BigDecimal price) {
        order.setExecutedPrice(price);
        order.setStatus(OrderStatus.SUCCESS);
        order.setExecutedAt(LocalDateTime.now());
    }

    private BigDecimal orderValue(BigDecimal price, BigDecimal quantity) {
        BigDecimal value = money(price.multiply(quantity));
        if (value.signum() <= 0) {
            throw new BadRequestException("Order value is too small");
        }
        return value;
    }

    private BigDecimal money(BigDecimal amount) {
        return amount.setScale(Wallet.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private String symbol(Coin coin) {
        return coin.getSymbol().toUpperCase();
    }

    private String formatQty(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }
}
