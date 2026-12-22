package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.dto.response.KlineResponse;
import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.NotFoundException;
import com.phuocnt.trading_platform_be.exception.ServiceUnavailableException;
import com.phuocnt.trading_platform_be.repository.CoinRepository;
import com.phuocnt.trading_platform_be.service.CoinCacheService;
import com.phuocnt.trading_platform_be.service.CoinService;
import com.phuocnt.trading_platform_be.service.ExchangeStreamService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class CoinServiceImpl implements CoinService {

    private final CoinRepository coinRepository;
    private final ObjectMapper objectMapper;
    private final CoinCacheService coinCacheService;

    @Value("${coingecko.base-url}")
    private String baseUrl;

    private final RestTemplate restTemplate = createRestTemplate();

    private static final int MAX_PAGE = 100;
    private static final int MAX_CHART_DAYS = 365;
    private static final int MAX_KLINES = 1000;
    private static final Pattern COIN_ID = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final ConcurrentHashMap<Integer, Object> pageLocks = new ConcurrentHashMap<>();

    private static RestTemplate createRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return new RestTemplate(factory);
    }

    /** GET request. Query values are always encoded, so user input cannot add parameters. */
    private String callApi(String provider, String url, Map<String, ?> query) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(url);
        query.keySet().forEach(name -> builder.queryParam(name, "{" + name + "}"));
        URI uri = builder.encode().buildAndExpand(query).toUri();

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("Accept", "application/json");
            return restTemplate.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        } catch (HttpClientErrorException.NotFound e) {
            throw new NotFoundException("Coin not found");
        } catch (RestClientException e) {
            log.warn("[{}] Request to {} failed: {}", provider, uri.getPath(), e.getMessage());
            throw new ServiceUnavailableException("Market data is temporarily unavailable. Please try again.");
        }
    }

    private String callCoinGecko(String path, Map<String, ?> query) {
        return callApi("CoinGecko", baseUrl + path, query);
    }

    private void requireValidCoinId(String coinId) {
        if (!COIN_ID.matcher(coinId).matches()) {
            throw new BadRequestException("Invalid coin id");
        }
    }

    private List<Coin> parseAndSaveCoins(String body) {
        List<Coin> coins = objectMapper.readValue(body, new TypeReference<List<Coin>>() {});
        long fetchedAt = System.currentTimeMillis();
        for (Coin coin : coins) {
            coinRepository.upsert(coin, fetchedAt);
            coin.setPriceFetchedAt(fetchedAt);
        }
        return coins;
    }

    @Override
    public List<Coin> getCoinsList(int page) {
        if (page < 1 || page > MAX_PAGE) {
            throw new BadRequestException("page must be between 1 and " + MAX_PAGE);
        }

        var cached = coinCacheService.getCoinList(page);
        if (cached.isPresent()) return cached.get();

        Object lock = pageLocks.computeIfAbsent(page, k -> new Object());
        synchronized (lock) {
            cached = coinCacheService.getCoinList(page);
            if (cached.isPresent()) return cached.get();

            // Chỉ 1 thread đến được đây
            log.info("[CoinGecko] Fetching page {} (cache miss)", page);
            List<Coin> coins = parseAndSaveCoins(callCoinGecko("/coins/markets", Map.of(
                    "vs_currency", "usd",
                    "order", "market_cap_desc",
                    "per_page", 10,
                    "page", page,
                    "sparkline", false)));
            coinCacheService.saveCoinList(page, coins);
            return coins;
        }
    }

    @Override
    public List<Coin> refreshCoins(Collection<String> coinIds) {
        return parseAndSaveCoins(callCoinGecko("/coins/markets", Map.of(
                "vs_currency", "usd",
                "ids", String.join(",", coinIds),
                "per_page", 250,
                "sparkline", false)));
    }

    @Override
    public String getMarketChart(String coinId, int days) {
        requireValidCoinId(coinId);
        if (days < 1 || days > MAX_CHART_DAYS) {
            throw new BadRequestException("days must be between 1 and " + MAX_CHART_DAYS);
        }
        return callCoinGecko("/coins/" + coinId + "/market_chart", Map.of("vs_currency", "usd", "days", days));
    }

    @Override
    public String getCoinDetail(String coinId) {
        requireValidCoinId(coinId);
        return callCoinGecko("/coins/" + coinId, Map.of(
                "localization", false,
                "tickers", false,
                "market_data", true,
                "community_data", false,
                "developer_data", false,
                "sparkline", false));
    }

    @Override
    public Coin findCoinById(String coinId) {
        return coinRepository.findById(coinId)
                .orElseThrow(() -> new NotFoundException("Coin not found: " + coinId));
    }

    @Override
    public String searchCoin(String keyword) {
        return callCoinGecko("/search", Map.of("query", keyword));
    }

    @Override
    public String getTop50CoinsByMarketCapRank() {
        return callCoinGecko("/coins/markets", Map.of(
                "vs_currency", "usd",
                "order", "market_cap_desc",
                "per_page", 50,
                "page", 1,
                "sparkline", false));
    }

    @Override
    public String getTrendingCoins() {
        return callCoinGecko("/search/trending", Map.of());
    }

    private static final Map<String, String> COIN_ID_TO_SYMBOL = Map.ofEntries(
            Map.entry("bitcoin",      "BTCUSDT"),
            Map.entry("ethereum",     "ETHUSDT"),
            Map.entry("binancecoin",  "BNBUSDT"),
            Map.entry("solana",       "SOLUSDT"),
            Map.entry("ripple",       "XRPUSDT"),
            Map.entry("cardano",      "ADAUSDT"),
            Map.entry("dogecoin",     "DOGEUSDT"),
            Map.entry("avalanche-2",  "AVAXUSDT"),
            Map.entry("polkadot",     "DOTUSDT"),
            Map.entry("matic-network","MATICUSDT")
    );

    @Override
    public List<KlineResponse> getKlines(String coinId, String interval, int limit) {
        String symbol = COIN_ID_TO_SYMBOL.get(coinId);
        if (symbol == null) throw new BadRequestException("Unsupported coin: " + coinId);
        if (!ExchangeStreamService.KLINE_INTERVALS.contains(interval)) {
            throw new BadRequestException("interval must be one of " + ExchangeStreamService.KLINE_INTERVALS);
        }

        String body = callApi("Binance", "https://api.binance.com/api/v3/klines", Map.of(
                "symbol", symbol,
                "interval", interval,
                "limit", Math.max(1, Math.min(limit, MAX_KLINES))));

        List<KlineResponse> result = new ArrayList<>();
        for (JsonNode kline : objectMapper.readTree(body)) {
            result.add(KlineResponse.builder()
                    .openTime(kline.get(0).asLong())
                    .open(kline.get(1).asText())
                    .high(kline.get(2).asText())
                    .low(kline.get(3).asText())
                    .close(kline.get(4).asText())
                    .volume(kline.get(5).asText())
                    .closeTime(kline.get(6).asLong())
                    .build());
        }
        log.debug("[Binance] Fetched {} klines for {}/{}", result.size(), coinId, interval);
        return result;
    }
}
