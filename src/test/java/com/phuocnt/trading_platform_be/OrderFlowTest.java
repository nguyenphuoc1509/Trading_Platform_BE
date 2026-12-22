package com.phuocnt.trading_platform_be;

import com.phuocnt.trading_platform_be.dto.request.OrderRequest;
import com.phuocnt.trading_platform_be.dto.response.PortfolioResponse;
import com.phuocnt.trading_platform_be.entity.Coin;
import com.phuocnt.trading_platform_be.entity.Order;
import com.phuocnt.trading_platform_be.entity.PortfolioItem;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.WalletTransaction;
import com.phuocnt.trading_platform_be.enums.OrderMode;
import com.phuocnt.trading_platform_be.enums.OrderStatus;
import com.phuocnt.trading_platform_be.enums.OrderType;
import com.phuocnt.trading_platform_be.exception.ApiException;
import com.phuocnt.trading_platform_be.exception.InsufficientBalanceException;
import com.phuocnt.trading_platform_be.exception.ServiceUnavailableException;
import com.phuocnt.trading_platform_be.mapper.PortfolioMapper;
import com.phuocnt.trading_platform_be.repository.CoinRepository;
import com.phuocnt.trading_platform_be.repository.OrderRepository;
import com.phuocnt.trading_platform_be.repository.PortfolioItemRepository;
import com.phuocnt.trading_platform_be.repository.UserRepository;
import com.phuocnt.trading_platform_be.scheduler.CoinSyncScheduler;
import com.phuocnt.trading_platform_be.scheduler.LimitOrderScheduler;
import com.phuocnt.trading_platform_be.service.CoinCacheService;
import com.phuocnt.trading_platform_be.service.CoinService;
import com.phuocnt.trading_platform_be.service.OrderExecutionService;
import com.phuocnt.trading_platform_be.service.OrderService;
import com.phuocnt.trading_platform_be.service.PortfolioService;
import com.phuocnt.trading_platform_be.service.PriceService;
import com.phuocnt.trading_platform_be.service.WalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/** Money and holdings must stay correct through every order path. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:orderflow;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@ActiveProfiles("test")
class OrderFlowTest {

    @Autowired private OrderService orderService;
    @Autowired private OrderExecutionService orderExecutionService;
    @Autowired private WalletService walletService;
    @Autowired private PortfolioService portfolioService;
    @Autowired private PriceService priceService;
    @Autowired private UserRepository userRepository;
    @Autowired private CoinRepository coinRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PortfolioItemRepository itemRepository;

    @MockitoBean private CoinCacheService coinCacheService;
    @MockitoSpyBean private CoinService coinService;
    // The tests trigger execution themselves
    @MockitoBean private LimitOrderScheduler limitOrderScheduler;
    @MockitoBean private CoinSyncScheduler coinSyncScheduler;

    private User user;
    private Coin coin;

    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();
        user = newUser();
        coin = newCoin();
        walletService.deposit(user.getId(), new BigDecimal("1000"));
    }

    // ---------- market orders ----------

    @Test
    void marketBuyThenSell_movesCashAndCoins() {
        livePrice("100");
        place(OrderType.BUY, OrderMode.MARKET, "2", null);
        assertCash("800", "0");
        assertHolding("2", "100");

        livePrice("150");
        place(OrderType.SELL, OrderMode.MARKET, "2", null);
        assertCash("1100", "0");
        assertThat(item()).isEmpty();
        assertLedgerMatchesAvailable();
    }

    @Test
    void marketBuy_withoutEnoughCash_isRejectedAndChangesNothing() {
        livePrice("100");
        assertThatThrownBy(() -> place(OrderType.BUY, OrderMode.MARKET, "11", null))
                .isInstanceOf(InsufficientBalanceException.class)
                .hasMessageContaining("Insufficient balance");
        assertCash("1000", "0");
        assertThat(item()).isEmpty();
    }

    @Test
    void marketOrder_neverUsesAStalePrice() {
        coin.setCurrentPrice(100d);
        coin.setPriceFetchedAt(System.currentTimeMillis() - 10 * 60_000);
        coinRepository.save(coin);
        doThrow(new ServiceUnavailableException("down")).when(coinService).refreshCoins(any());

        assertThatThrownBy(() -> place(OrderType.BUY, OrderMode.MARKET, "1", null))
                .isInstanceOf(ServiceUnavailableException.class);
        assertCash("1000", "0");
    }

    @Test
    void marketOrder_refreshesAStalePriceFirst() {
        coin.setCurrentPrice(100d);
        coin.setPriceFetchedAt(System.currentTimeMillis() - 10 * 60_000);
        coinRepository.save(coin);
        Coin refreshed = new Coin();
        refreshed.setId(coin.getId());
        refreshed.setCurrentPrice(120d);
        doReturn(List.of(refreshed)).when(coinService).refreshCoins(any());

        assertThat(place(OrderType.BUY, OrderMode.MARKET, "1", null).getExecutedPrice()).isEqualByComparingTo("120");
        assertCash("880", "0");
    }

    @Test
    void firstBuysAtTheSameTime_createOneHolding() throws Exception {
        livePrice("10");
        Callable<Object> buy = () -> place(OrderType.BUY, OrderMode.MARKET, "1", null);
        runTogether(buy, buy, buy, buy);

        assertHolding("4", "10");
        assertCash("960", "0");
    }

    // ---------- limit orders ----------

    @Test
    void limitBuy_atATinyPrice_canBeCancelledWithAFullRefund() {
        Order order = place(OrderType.BUY, OrderMode.LIMIT, "1000000", "0.00001");
        assertCash("990", "10");
        assertThat(reload(order).getPrice()).isEqualByComparingTo("0.00001");

        orderService.cancelOrder(user, order.getId());
        assertCash("1000", "0");
        assertLedgerMatchesAvailable();
    }

    @Test
    void limitBuy_fillsBelowTheLimitAndRefundsTheDifference() {
        Order order = place(OrderType.BUY, OrderMode.LIMIT, "1000000", "0.00005");
        assertCash("950", "50");

        livePrice("0.00006");
        orderService.executePendingLimitOrder();
        assertThat(reload(order).getStatus()).isEqualTo(OrderStatus.PENDING);

        livePrice("0.00004");
        orderService.executePendingLimitOrder();
        assertThat(reload(order).getStatus()).isEqualTo(OrderStatus.SUCCESS);
        assertCash("960", "0");
        assertHolding("1000000", "0.00004");
        assertLedgerMatchesAvailable();
    }

    @Test
    void cancellingALimitSell_restoresCoinsWithTheirCost() {
        livePrice("100");
        place(OrderType.BUY, OrderMode.MARKET, "3", null);
        Order order = place(OrderType.SELL, OrderMode.LIMIT, "3", "200");
        assertThat(item()).isEmpty();

        orderService.cancelOrder(user, order.getId());
        assertHolding("3", "100");
    }

    @Test
    void cancelAndExecuteAtTheSameTime_onlyOneWins() throws Exception {
        for (int i = 0; i < 15; i++) {
            user = newUser();
            walletService.deposit(user.getId(), new BigDecimal("1000"));
            livePrice("100");
            place(OrderType.BUY, OrderMode.MARKET, "1", null);
            Order order = place(OrderType.SELL, OrderMode.LIMIT, "1", "100");

            runTogether(
                    () -> orderService.cancelOrder(user, order.getId()),
                    () -> orderExecutionService.executeLimitOrder(order.getId(), new BigDecimal("100")));

            if (reload(order).getStatus() == OrderStatus.SUCCESS) {
                assertCash("1000", "0");
                assertThat(item()).isEmpty();
            } else {
                assertThat(reload(order).getStatus()).isEqualTo(OrderStatus.CANCELLED);
                assertCash("900", "0");
                assertHolding("1", "100");
            }
        }
    }

    @Test
    void cancellingTwiceAtTheSameTime_refundsOnce() throws Exception {
        place(OrderType.BUY, OrderMode.LIMIT, "1", "300"); // other locked cash that must not be released
        Order order = place(OrderType.BUY, OrderMode.LIMIT, "1", "200");
        Callable<Object> cancel = () -> orderService.cancelOrder(user, order.getId());
        runTogether(cancel, cancel, cancel);
        assertCash("700", "300");
    }

    @Test
    void oneBrokenOrder_doesNotBlockTheOthers() {
        Order broken = place(OrderType.BUY, OrderMode.LIMIT, "1", "100");
        broken = reload(broken);
        broken.setLockedAmount(new BigDecimal("5000")); // more than the wallet has locked
        orderRepository.save(broken);
        Order healthy = place(OrderType.BUY, OrderMode.LIMIT, "1", "100");

        livePrice("90");
        orderService.executePendingLimitOrder();

        assertThat(reload(healthy).getStatus()).isEqualTo(OrderStatus.SUCCESS);
        assertThat(reload(broken).getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void failedOrder_returnsTheReservedCash() {
        Order order = place(OrderType.BUY, OrderMode.LIMIT, "1", "100");
        orderExecutionService.failOrder(order.getId(), "test");
        assertThat(reload(order).getStatus()).isEqualTo(OrderStatus.FAILED);
        assertCash("1000", "0");
    }

    @Test
    void anotherUsersOrder_cannotBeCancelled() {
        Order order = place(OrderType.BUY, OrderMode.LIMIT, "1", "100");
        User other = newUser();
        assertThatThrownBy(() -> orderService.cancelOrder(other, order.getId())).isInstanceOf(ApiException.class);
        assertCash("900", "100");
    }

    // ---------- reading ----------

    @Test
    void portfolioTotal_matchesTheItemsAtTheLivePrice() {
        livePrice("100");
        place(OrderType.BUY, OrderMode.MARKET, "2", null);
        livePrice("130");

        PortfolioResponse response = PortfolioMapper.toPortfolioResponse(portfolioService.getPortfolio(user),
                itemRepository.findByPortfolio(portfolioService.getPortfolio(user)), priceService::getDisplayPrice);
        assertThat(response.getTotalValue()).isEqualTo("260.0000");
        assertThat(response.getItems().get(0).getCurrentValue()).isEqualTo("260.0000");
        assertThat(response.getItems().get(0).isProfitable()).isTrue();
    }

    @Test
    void orderHistory_isPaged() {
        for (int i = 0; i < 3; i++) place(OrderType.BUY, OrderMode.LIMIT, "1", "10");
        assertThat(orderService.getOrdersByUser(user, 0, 2)).hasSize(2);
        assertThat(orderService.getOrdersByUser(user, 1, 2)).hasSize(1);
        assertThatThrownBy(() -> orderService.getOrdersByUser(user, 0, 100000)).isInstanceOf(ApiException.class);
    }

    @Test
    void upsert_storesWhenThePriceWasFetched() {
        coin.setCurrentPrice(42d);
        coinRepository.upsert(coin, 123456789L);
        Coin saved = coinRepository.findById(coin.getId()).orElseThrow();
        assertThat(saved.getCurrentPrice()).isEqualTo(42d);
        assertThat(saved.getPriceFetchedAt()).isEqualTo(123456789L);
    }

    // ---------- helpers ----------

    private User newUser() {
        User u = new User();
        u.setEmail(UUID.randomUUID() + "@test.com");
        u.setPassword("x");
        return userRepository.save(u);
    }

    private Coin newCoin() {
        Coin c = new Coin();
        c.setId("coin-" + UUID.randomUUID());
        c.setSymbol("tst");
        c.setName("Test");
        return coinRepository.save(c);
    }

    private void livePrice(String price) {
        when(coinCacheService.getPrice(coin.getId())).thenReturn(Optional.of(price));
    }

    private Order place(OrderType type, OrderMode mode, String quantity, String limitPrice) {
        OrderRequest request = new OrderRequest();
        request.setCoinId(coin.getId());
        request.setQuantity(new BigDecimal(quantity));
        request.setMode(mode);
        request.setLimitPrice(limitPrice == null ? null : new BigDecimal(limitPrice));
        return orderService.placeOrder(user, request, type);
    }

    private Order reload(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow();
    }

    private Optional<PortfolioItem> item() {
        List<PortfolioItem> items = itemRepository.findByPortfolio(portfolioService.getPortfolio(user));
        assertThat(items).hasSizeLessThanOrEqualTo(1);
        return items.stream().findFirst();
    }

    private void assertHolding(String quantity, String averagePrice) {
        assertThat(item()).hasValueSatisfying(i -> {
            assertThat(i.getQuantity()).isEqualByComparingTo(quantity);
            assertThat(i.getAvgBuyPrice()).isEqualByComparingTo(averagePrice);
        });
    }

    private void assertCash(String available, String locked) {
        var wallet = walletService.getWalletByUserId(user.getId());
        assertThat(wallet.getAvailableBalance()).isEqualByComparingTo(available);
        assertThat(wallet.getLockedBalance()).isEqualByComparingTo(locked);
    }

    private void assertLedgerMatchesAvailable() {
        BigDecimal sum = walletService.getTransactionHistory(user.getId()).stream()
                .map(WalletTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sum).isEqualByComparingTo(walletService.getWalletByUserId(user.getId()).getAvailableBalance());
    }

    /** Starts all tasks at once. A task may lose with an ApiException; anything else fails the test. */
    @SafeVarargs
    private void runTogether(Callable<Object>... tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.length);
        try (var pool = new AutoClosingPool(Executors.newFixedThreadPool(tasks.length))) {
            List<Future<Object>> results = new java.util.ArrayList<>();
            for (Callable<Object> task : tasks) {
                results.add(pool.executor().submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (ApiException e) {
                        return e;
                    }
                }));
            }
            for (Future<Object> result : results) result.get();
        }
    }

    private record AutoClosingPool(ExecutorService executor) implements AutoCloseable {
        @Override
        public void close() {
            executor.shutdownNow();
        }
    }
}
