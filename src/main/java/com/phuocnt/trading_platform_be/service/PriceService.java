package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.exception.ServiceUnavailableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Single source of prices. Orders may only be filled at a fresh price:
 * the Binance stream first (expires from Redis when the stream stops), then a
 * CoinGecko price that was fetched less than {@code trading.price.max-age} ago.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PriceService {

    private final CoinCacheService coinCacheService;
    private final CoinService coinService;

    @Value("${trading.price.max-age:60s}")
    private Duration maxAge;

    /** Fresh price for one coin, fetched on demand. Rejects the request if there is none. */
    public BigDecimal requireFreshPrice(Coin coin) {
        BigDecimal price = getFreshPrices(List.of(coin)).get(coin.getId());
        if (price == null) {
            throw new ServiceUnavailableException(
                    "Price for " + coin.getName() + " is temporarily unavailable. Please try again.");
        }
        return price;
    }

    /** Fresh prices by coin id. Coins without one are left out. */
    public Map<String, BigDecimal> getFreshPrices(Collection<Coin> coins) {
        Map<String, BigDecimal> prices = new HashMap<>();
        List<String> stale = new ArrayList<>();

        for (Coin coin : coins) {
            if (prices.containsKey(coin.getId()) || stale.contains(coin.getId())) continue;
            findKnownFreshPrice(coin).ifPresentOrElse(
                    price -> prices.put(coin.getId(), price),
                    () -> stale.add(coin.getId()));
        }

        if (!stale.isEmpty()) {
            try {
                for (Coin refreshed : coinService.refreshCoins(stale)) {
                    toPrice(refreshed).ifPresent(price -> prices.put(refreshed.getId(), price));
                }
            } catch (RuntimeException e) {
                log.warn("[Price] Could not refresh {}: {}", stale, e.getMessage());
            }
        }
        return prices;
    }

    /** Best known price for display only. It may be stale, so never fill an order with it. */
    public BigDecimal getDisplayPrice(Coin coin) {
        return livePrice(coin).or(() -> toPrice(coin)).orElse(BigDecimal.ZERO);
    }

    private Optional<BigDecimal> findKnownFreshPrice(Coin coin) {
        return livePrice(coin).or(() -> isFresh(coin) ? toPrice(coin) : Optional.empty());
    }

    private Optional<BigDecimal> livePrice(Coin coin) {
        return coinCacheService.getPrice(coin.getId())
                .map(BigDecimal::new)
                .filter(price -> price.signum() > 0);
    }

    private boolean isFresh(Coin coin) {
        return coin.getPriceFetchedAt() != null
                && System.currentTimeMillis() - coin.getPriceFetchedAt() <= maxAge.toMillis();
    }

    private Optional<BigDecimal> toPrice(Coin coin) {
        return Optional.ofNullable(coin.getCurrentPrice())
                .map(BigDecimal::valueOf)
                .filter(price -> price.signum() > 0);
    }
}
