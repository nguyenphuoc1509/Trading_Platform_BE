package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.entity.Portfolio;
import com.phuocnt.trading_platform_be.entity.PortfolioItem;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.NotFoundException;
import com.phuocnt.trading_platform_be.repository.PortfolioItemRepository;
import com.phuocnt.trading_platform_be.repository.PortfolioRepository;
import com.phuocnt.trading_platform_be.service.PortfolioService;
import com.phuocnt.trading_platform_be.service.PriceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioServiceImpl implements PortfolioService {

    private static final int PRICE_SCALE = 8;

    private final PortfolioRepository portfolioRepository;
    private final PortfolioItemRepository portfolioItemRepository;
    private final PriceService priceService;
    private final PlatformTransactionManager transactionManager;

    @Override
    public Portfolio getPortfolio(User user) {
        return portfolioRepository.findByUserId(user.getId()).orElseGet(() -> {
            createPortfolio(user);
            return portfolioRepository.findByUserId(user.getId())
                    .orElseThrow(() -> new NotFoundException("Portfolio not found"));
        });
    }

    private Portfolio getPortfolioForUpdate(User user) {
        return portfolioRepository.findByUserIdForUpdate(user.getId()).orElseGet(() -> {
            createPortfolio(user);
            return portfolioRepository.findByUserIdForUpdate(user.getId())
                    .orElseThrow(() -> new NotFoundException("Portfolio not found"));
        });
    }

    // Own transaction: losing the race to another request must not break the caller's transaction
    private void createPortfolio(User user) {
        TransactionTemplate newTransaction = new TransactionTemplate(transactionManager);
        newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            newTransaction.executeWithoutResult(status -> {
                Portfolio portfolio = new Portfolio();
                portfolio.setUser(user);
                portfolioRepository.saveAndFlush(portfolio);
            });
        } catch (DataIntegrityViolationException e) {
            log.debug("[Portfolio] Already created by another request for user {}", user.getId());
        }
    }

    @Override
    @Transactional
    public void addCoinToPortfolio(User user, Coin coin, BigDecimal quantity, BigDecimal price) {
        Portfolio portfolio = getPortfolioForUpdate(user);
        addToItem(portfolio, coin, quantity, price);
        updatePortfolioValue(portfolio);
    }

    @Override
    @Transactional
    public BigDecimal removeCoinFromPortfolio(User user, Coin coin, BigDecimal quantity) {
        Portfolio portfolio = getPortfolioForUpdate(user);

        PortfolioItem item = portfolioItemRepository
                .findByPortfolioAndCoinForUpdate(portfolio, coin)
                .orElseThrow(() -> new BadRequestException("You don't own any " + coin.getName()));

        if (item.getQuantity().compareTo(quantity) < 0) {
            throw new BadRequestException("You don't have enough " + coin.getName() + " to sell");
        }

        BigDecimal remaining = item.getQuantity().subtract(quantity);
        if (remaining.signum() == 0) {
            portfolioItemRepository.delete(item);
        } else {
            item.setQuantity(remaining);
            portfolioItemRepository.save(item);
        }

        updatePortfolioValue(portfolio);
        return item.getAvgBuyPrice();
    }

    @Override
    @Transactional
    public void restoreCoinToPortfolio(User user, Coin coin, BigDecimal quantity, BigDecimal avgBuyPrice) {
        Portfolio portfolio = getPortfolioForUpdate(user);
        addToItem(portfolio, coin, quantity, avgBuyPrice);
        updatePortfolioValue(portfolio);
    }

    /** @param price cost per coin, or null if unknown (keeps the current average) */
    private void addToItem(Portfolio portfolio, Coin coin, BigDecimal quantity, BigDecimal price) {
        Optional<PortfolioItem> existingItem =
                portfolioItemRepository.findByPortfolioAndCoinForUpdate(portfolio, coin);

        if (existingItem.isEmpty()) {
            PortfolioItem item = new PortfolioItem();
            item.setPortfolio(portfolio);
            item.setCoin(coin);
            item.setQuantity(quantity);
            item.setAvgBuyPrice(price == null ? BigDecimal.ZERO : price);
            portfolioItemRepository.save(item);
            return;
        }

        PortfolioItem item = existingItem.get();
        BigDecimal totalQuantity = item.getQuantity().add(quantity);
        if (price != null) {
            item.setAvgBuyPrice(item.getAvgBuyPrice().multiply(item.getQuantity())
                    .add(price.multiply(quantity))
                    .divide(totalQuantity, PRICE_SCALE, RoundingMode.HALF_UP));
        }
        item.setQuantity(totalQuantity);
        portfolioItemRepository.save(item);
    }

    private void updatePortfolioValue(Portfolio portfolio) {
        BigDecimal total = portfolioItemRepository.findByPortfolio(portfolio)
                .stream()
                .map(item -> priceService.getDisplayPrice(item.getCoin()).multiply(item.getQuantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        portfolio.setTotalValue(total);
        portfolio.setUpdatedAt(LocalDateTime.now());
        portfolioRepository.save(portfolio);
    }
}
