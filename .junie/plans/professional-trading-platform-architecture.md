---
sessionId: session-260921-124950-1dl3
---

# Requirements

### Overview & Goals
The objective of this plan is to evolve the current prototype trading backend (`Trading_Platform_BE`) into a production-grade, institutional-quality cryptocurrency exchange platform comparable to industry leaders such as **Binance**, **OKX**, and **Bybit**.

The target architecture transforms the current simulated spot broker model into a high-performance, multi-asset trading engine with double-entry accounting, in-memory order book matching, institutional REST & WebSocket APIs, and financial-grade risk and security controls.

### Scope
#### In Scope
1. **Institutional Security & Programmatic API**:
   - HMAC-SHA256 API Key management with granular permission scopes (`READ`, `SPOT_TRADE`, `FUTURES`, `WITHDRAW`), IP whitelisting, and timestamp window validation.
   - Distributed token-bucket rate limiting via Redis per IP and per UID/API Key.
   - TOTP 2FA (RFC 6238 / Google Authenticator) integration in addition to email OTP.
2. **Multi-Asset Balance & Double-Entry Ledger**:
   - Multi-asset account balances per user (`BTC`, `ETH`, `USDT`, `SOL`, `BNB`, etc.) replacing single fiat balance.
   - Sub-wallet segmentation: **Spot Wallet**, **Funding Wallet**, and **Futures Wallet**.
   - Immutable double-entry accounting ledger ensuring debits equal credits for every balance movement.
3. **Advanced Order Execution & Matching Engine**:
   - Professional order types: `MARKET`, `LIMIT`, `STOP_LOSS`, `STOP_LOSS_LIMIT`, `TAKE_PROFIT`, `TAKE_PROFIT_LIMIT`, and `OCO` (One-Cancels-the-Other).
   - Time-in-Force execution rules: `GTC` (Good 'Til Canceled), `IOC` (Immediate-Or-Cancel), `FOK` (Fill-Or-Kill), `POST_ONLY`.
   - In-memory Central Limit Order Book (CLOB) matching engine with price-time priority (FIFO) and partial fill processing.
   - Tiered Maker / Taker fee calculations with VIP trading volume tracking.
4. **Real-Time Market Data & User Stream Gateways**:
   - Level 2 / Level 3 Order Book Depth snapshots and incremental delta streams.
   - OHLCV Kline aggregation engine supporting standard intervals (`1m`, `5m`, `15m`, `1h`, `4h`, `1d`).
   - Binance-style Private User Data Stream authenticated via ephemeral `listenKey` for live execution reports and balance updates.
5. **Production Infrastructure & Observability**:
   - Flyway database migration scripts replacing Hibernate automatic DDL schema updates.
   - Micrometer / Prometheus metrics tracking matching latency (P95/P99), order ingestion throughput, and active WebSocket sessions.
   - High-concurrency race condition testing and Testcontainers integration test suite.

#### Out of Scope (Future Phases)
- Real blockchain node RPC integrations and on-chain multi-signature cold/hot wallet management.
- Fiat currency banking gateways (SEPA / SWIFT / ACH rails).
- Advanced derivatives liquidation engine and cross-margin collateral optimization (planned for Derivatives Phase).

### User Stories
- **As a Retail Trader**, I want to place conditional orders (Stop-Loss, Take-Profit, OCO) so that I can automate my risk management and exit strategies without monitoring charts 24/7.
- **As an Algorithmic Trader / Bot Operator**, I want to generate HMAC-signed API Keys with IP whitelists and consume low-latency WebSocket market depth streams so that I can execute programmatic trading strategies reliably.
- **As a Trader**, I want to hold multiple cryptocurrency balances (USDT, BTC, ETH) and transfer funds between my Spot and Funding wallets instantly with zero slippage.
- **As an Exchange Operator / Compliance Officer**, I want a double-entry ledger and detailed audit logs so that every single satoshi/cent on the exchange is provably accounted for with zero balance drift.

# Technical Design

### Current Implementation
The current codebase provides a foundational structure:
- **Authentication**: JWT token authentication with email verification code and 2FA OTP (`AuthController`, `JwtService`, `TwoFactorOTPService`).
- **Wallet**: Single-currency balance tracking (`Wallet.java`) with simple lock/unlock methods directly modifying available balances.
- **Orders & Execution**: Basic Market and Limit orders (`OrderServiceImpl.java`). Limit orders rely on a polling scheduler (`LimitOrderScheduler.java`) checking live prices against a single user portfolio instead of matching against a counterparty order book.
- **Market Data**: External Binance stream consumer (`ExchangeStreamService.java`) that caches prices in Redis and broadcasts them via Spring STOMP WebSocket (`PriceWebSocketController.java`).
- **Database & Config**: MySQL with `ddl-auto: update`, Redis cache for ticker prices.

### Key Decisions
1. **In-Memory Central Limit Order Book (CLOB) with Asynchronous Settlement**:
   - *Decision*: Maintain the live order book in memory per symbol using `ConcurrentSkipListMap` (Price levels) and FIFO linked queues for order matching. Match trades in memory in sub-millisecond time, then publish execution events to an asynchronous processing queue (Redis Streams / Spring Application Events) for ledger settlement and DB persistence.
   - *Rationale*: Database-driven matching cannot handle high-frequency trading throughput. In-memory matching provides sub-millisecond execution while asynchronous persistence guarantees durability.
2. **Multi-Asset Double-Entry Ledger**:
   - *Decision*: Implement an immutable ledger journal where every trade, deposit, withdrawal, fee, and transfer generates paired debit and credit journal entries. User balances become materialized views backed by strict optimistic locking (`@Version`).
   - *Rationale*: Industry standard for financial platforms (Binance, Coinbase, Stripe). Eliminates money-creation bugs and provides an irrefutable audit trail.
3. **Binance-Compatible API Standards**:
   - *Decision*: Standardize REST and WebSocket contracts matching Binance conventions (`X-MBX-APIKEY`, `signature` query parameter, `listenKey` for user data streams, `s`, `e`, `b`, `a` JSON payloads).
   - *Rationale*: Allows easy integration with existing algorithmic trading libraries (CCXT, Binance connector SDKs) and ensures familiar UX for experienced crypto traders.
4. **Flyway Database Migration over Hibernate DDL**:
   - *Decision*: Replace `spring.jpa.hibernate.ddl-auto=update` with versioned Flyway migration scripts.
   - *Rationale*: Critical for financial systems to prevent accidental column drops or type mutations in production environments.

### Architecture Diagram
```mermaid
graph TD
    subgraph Clients
        WebClient[Web / Mobile UI]
        BotClient[Algo Trading Bots / API]
    end

    subgraph API Gateway & Security
        SecurityFilter[Auth & HMAC Signature Filter]
        RateLimiter[Redis Token-Bucket Rate Limiter]
        WsGateway[WebSocket Gateway Hub]
    end

    subgraph Core Trading Services
        OrderService[Order Management Service]
        MatchingEngine[In-Memory CLOB Matching Engine]
        RiskEngine[Pre-Trade Risk & Balance Check]
        StopOrderEngine[Conditional Stop Order Engine]
    end

    subgraph Ledger & Storage
        LedgerService[Double-Entry Ledger Service]
        BalanceManager[Multi-Asset Balance Manager]
        MarketDataService[OHLCV & Depth Aggregator]
        DB[(MySQL Database)]
        RedisCache[(Redis Cache & Streams)]
    end

    Clients --> SecurityFilter
    SecurityFilter --> RateLimiter
    RateLimiter --> OrderService
    Clients --> WsGateway

    OrderService --> RiskEngine
    RiskEngine --> BalanceManager
    RiskEngine --> MatchingEngine
    MatchingEngine --> StopOrderEngine
    MatchingEngine --> MarketDataService
    MatchingEngine --> LedgerService

    LedgerService --> DB
    BalanceManager --> DB
    MarketDataService --> RedisCache
    MarketDataService --> WsGateway
    LedgerService --> WsGateway
```

### Proposed Changes & Module Design

#### 1. Security & API Key Module (`com.phuocnt.trading_platform_be.security`)
- `ApiKey`: Entity storing user association, hashed API secret (`sha256`), permissions (`READ`, `TRADE`, `WITHDRAW`), IP whitelist (CIDR/comma-separated), created/expires timestamps.
- `ApiKeyAuthFilter`: Spring Security filter validating `X-MBX-APIKEY`, timestamp against server clock (`recvWindow` default 5000ms), and `signature` (HMAC-SHA256 of query/body string).
- `RateLimitingService`: Redis Lua script-based token bucket tracking requests per minute by IP and user ID.
- `TotpService`: RFC 6238 TOTP generator and QR code provisioning for Google Authenticator.

#### 2. Multi-Asset Wallet & Ledger Module (`com.phuocnt.trading_platform_be.ledger`)
- `Asset`: Entity defining supported assets (`BTC`, `ETH`, `USDT`, `SOL`) with precision decimals, min deposit/withdrawal, and status (`TRADING`, `DISABLED`).
- `UserBalance`: Entity with composite key `(userId, assetSymbol, walletType)` tracking `freeAmount`, `lockedAmount`, and optimistic locking `version`.
- `WalletType`: Enum `[SPOT, FUNDING, FUTURES]`.
- `LedgerJournal` & `LedgerEntry`: Double-entry accounting journal. Every balance modification writes two entries:
  - Account Debit: Source account decrease or liability change.
  - Account Credit: Destination account increase or fee account.
- `LedgerService`: Transactional service executing atomic financial operations (lock balance, execute trade settlement, transfer between sub-wallets).

#### 3. Matching Engine & Order Management (`com.phuocnt.trading_platform_be.engine`)
- `Order`: Refactored to support `OrderType` (`LIMIT`, `MARKET`, `STOP_LOSS_LIMIT`, `TAKE_PROFIT_LIMIT`, `OCO`), `TimeInForce` (`GTC`, `IOC`, `FOK`, `POST_ONLY`), `filledQuantity`, `cumulativeQuoteQuantity`, `status` (`NEW`, `PARTIALLY_FILLED`, `FILLED`, `CANCELED`, `REJECTED`, `EXPIRED`).
- `OrderBook`: In-memory data structure containing:
  - `bids`: `ConcurrentSkipListMap<BigDecimal, LinkedList<OrderBookEntry>>` in descending price order.
  - `asks`: `ConcurrentSkipListMap<BigDecimal, LinkedList<OrderBookEntry>>` in ascending price order.
- `MatchingEngine`: High-performance matching loop that matches bid/ask crosses, computes partial fills, calculates maker/taker fees, emits `TradeExecution` events, and updates order book state.
- `StopOrderEngine`: Monitors real-time ticker prices; upon price trigger condition (`stopPrice` reached), submits corresponding Limit/Market order into the matching book.

#### 4. Real-Time Market Data & User Stream Gateway (`com.phuocnt.trading_platform_be.market`)
- `OrderBookDepthService`: Generates L2 depth snapshots (top 5/10/20 bids/asks) and pushes incremental diff streams over WebSocket topic `/topic/depth/{symbol}`.
- `KlineAggregationService`: Aggregates matched trade executions into standard OHLCV candles (1m, 5m, 15m, 1h, 1d) and persists completed bars.
- `UserDataStreamService`: Generates temporary 60-minute `listenKey` tokens for users. Manages private WebSocket sessions over `/ws/user/{listenKey}` broadcasting real-time balance changes and order execution reports.

#### 5. Database Schema & Infrastructure
- Add Flyway dependency and migration scripts in `src/main/resources/db/migration/V1__*.sql`.
- Add Spring Boot Actuator and Prometheus Micrometer metrics configuration in `pom.xml` and `application.yaml`.

### File Structure Changes
```
src/main/java/com/phuocnt/trading_platform_be/
├── config/
│   ├── ApiKeySecurityConfig.java         (New: HMAC authentication configuration)
│   ├── MetricsConfig.java                (New: Micrometer / Prometheus metrics)
│   └── WebSocketSecurityConfig.java      (New: Private user stream auth)
├── controller/
│   ├── ApiKeyController.java             (New: API Key management REST endpoints)
│   ├── MarketDataController.java         (New: Order book depth & Kline REST API)
│   ├── UserStreamWebSocketController.java(New: ListenKey private stream gateway)
│   └── ... (Existing controllers updated)
├── engine/                               (New: High-throughput matching engine package)
│   ├── CentralLimitOrderBook.java
│   ├── MatchingEngine.java
│   ├── MatchingEngineRegistry.java
│   ├── OrderBookEntry.java
│   ├── StopOrderTriggerEngine.java
│   └── TradeExecutionEvent.java
├── entity/
│   ├── ApiKey.java                       (New)
│   ├── Asset.java                        (New)
│   ├── UserBalance.java                  (New: Replaces single-currency Wallet)
│   ├── LedgerJournal.java                (New: Double-entry journal header)
│   ├── LedgerEntry.java                  (New: Double-entry debit/credit record)
│   ├── Trade.java                        (New: Matched trade execution entity)
│   └── ... (Order, User, Coin updated)
├── enums/
│   ├── OrderSide.java                    (BUY, SELL)
│   ├── OrderTimeInForce.java             (GTC, IOC, FOK, POST_ONLY)
│   ├── WalletType.java                   (SPOT, FUNDING, FUTURES)
│   └── ...
├── ledger/                               (New: Double-entry accounting package)
│   ├── LedgerService.java
│   └── impl/LedgerServiceImpl.java
├── rate_limiting/                        (New: Redis token bucket rate limiter)
│   ├── RateLimitingFilter.java
│   └── RateLimitingService.java
├── repository/
│   ├── ApiKeyRepository.java             (New)
│   ├── AssetRepository.java              (New)
│   ├── UserBalanceRepository.java        (New)
│   ├── LedgerEntryRepository.java        (New)
│   ├── LedgerJournalRepository.java      (New)
│   └── TradeRepository.java              (New)
└── service/
    ├── ApiKeyService.java                (New)
    ├── MarketDataService.java            (New)
    ├── UserDataStreamService.java        (New)
    └── ...
```

### Risks & Mitigations
- **Race conditions during concurrent order placement**: Mitigated using optimistic locking (`@Version`) on user balances and in-memory single-writer or partitioned actor pattern per trading pair in the matching engine.
- **Server restart causing in-memory order book loss**: Mitigated by replaying open `PENDING`/`PARTIALLY_FILLED` orders from the database into the in-memory order book during application startup lifecycle (`ApplicationReadyEvent`).
- **Memory consumption from high-frequency market data**: Mitigated by capping order book depth in memory (e.g., top 1000 price levels per pair) and pruning stale filled/canceled orders.

# Testing

### Validation Approach
Verification follows a multi-tiered testing strategy:
1. **Unit & Mathematical Integrity Tests**: Verify double-entry ledger calculations, fee rounding modes (Half-Up), and HMAC signature hashing.
2. **Matching Engine Simulation**: Test order priority matching (Price-Time FIFO), partial fills, and complex order trigger cascades (Stop-Loss, OCO).
3. **High-Concurrency Race Condition Tests**: Use Testcontainers to simulate concurrent trade submissions and balance transfers under contention.
4. **API & Security Tests**: Verify invalid signatures, expired timestamps, rate limit breaches (HTTP 429), and unauthorized scope access.

### Key Scenarios
- **Scenario 1: Limit Order Crossing and Partial Execution**
  - Place a limit sell order for 1.5 BTC at $60,000.
  - Counterparty places a limit buy order for 1.0 BTC at $60,000.
  - Verify buy order status becomes `FILLED`, sell order status becomes `PARTIALLY_FILLED` with remaining quantity 0.5 BTC.
  - Verify maker and taker fees are correctly calculated and credited to exchange fee account.
  - Verify double-entry ledger entries balance to zero difference.
- **Scenario 2: OCO (One-Cancels-the-Other) Order Trigger**
  - User places an OCO sell order with Limit price $65,000 and Stop price $55,000 with Limit $54,500.
  - Price drops to $55,000.
  - Verify the take-profit limit order at $65,000 is automatically canceled, and the stop-limit order at $54,500 is placed into the order book.
- **Scenario 3: HMAC-SHA256 API Authentication and Rate Limiting**
  - Send signed request with valid API key and secret. Verify HTTP 200.
  - Send request with expired `timestamp` (> 5000ms drift). Verify HTTP 400 Bad Request (`TIMESTAMP_AHEAD` / `RECV_WINDOW`).
  - Send 1200 requests within 60 seconds from same API key. Verify HTTP 429 Too Many Requests with `Retry-After` header.
- **Scenario 4: Multi-Wallet Internal Transfer**
  - Transfer 500 USDT from `FUNDING` wallet to `SPOT` wallet.
  - Verify `FUNDING` balance decreases by 500, `SPOT` balance increases by 500.
  - Verify total user equity remains constant and two corresponding ledger entries are created in a single database transaction.

### Edge Cases
- **Negative Balance Prevention**: Concurrent order placement exceeding available balance must fail fast before matching with `INSUFFICIENT_BALANCE`.
- **System Clock Skew**: Handled via configurable `recvWindow` tolerance in API request headers.
- **WebSocket Reconnection**: Clients reconnecting receive a fresh Order Book L2 Snapshot before applying incremental diffs to prevent order book desynchronization.

# Delivery Steps

###   Step 1: Implement Institutional Security, API Key Management, and Rate Limiting
The platform provides institutional-grade API key authentication with HMAC-SHA256 signatures, IP whitelisting, permission scopes, and distributed Redis token-bucket rate limiting.

- Create `ApiKey` entity and repository supporting SHA-256 hashed secret storage, permission scopes (`READ`, `SPOT_TRADE`, `FUTURES`, `WITHDRAW`), IP whitelists, and expiration timestamps.
- Implement `ApiKeyAuthenticationFilter` to validate `X-MBX-APIKEY`, `timestamp`, `recvWindow` tolerance, and `signature` HMAC verification across incoming programmatic requests.
- Implement distributed rate limiting filter via Redis and Lua scripts (token bucket algorithm) enforcing tiered IP and UID request weight limits with 429 Too Many Requests response headers.
- Extend `UserService` and `AuthController` with TOTP Authenticator (Google Authenticator / RFC 6238) support alongside existing email OTP.

###   Step 2: Implement Multi-Asset Wallet Architecture and Double-Entry Ledger System
The platform supports multiple asset balances per user (BTC, ETH, USDT, etc.) backed by a strict double-entry ledger ensuring zero balance anomalies and financial auditability.

- Introduce `AssetBalance` entity replacing single-currency wallet model, tracking `freeBalance`, `lockedBalance`, and `stakedBalance` per `(userId, assetSymbol)` with optimistic locking (`@Version`).
- Implement `LedgerJournal` and `LedgerEntry` entities and `LedgerService` implementing double-entry accounting where every financial movement consists of balanced debits and credits across platform liability and asset accounts.
- Implement sub-account/wallet routing allowing seamless internal transfers between `SPOT`, `FUNDING`, and `FUTURES` wallets.
- Refactor `WalletServiceImpl` and `WalletController` to utilize the new multi-asset balance repository and double-entry transaction posting pipeline.

###   Step 3: Build High-Throughput Matching Engine and Advanced Order Management
The platform supports professional order types (Market, Limit, Stop-Loss, Take-Profit, OCO) executed against a high-throughput in-memory Central Limit Order Book matching engine.

- Expand `Order` entity, enums, and DTOs to support `STOP_LOSS_LIMIT`, `TAKE_PROFIT_LIMIT`, `OCO` (One-Cancels-the-Other), and time-in-force policies (`GTC`, `IOC`, `FOK`, `POST_ONLY`).
- Implement in-memory `OrderBook` with Red-Black tree price levels (`ConcurrentSkipListMap`) and FIFO queue matching for bids and asks per trading symbol.
- Implement `MatchingEngineService` to process incoming orders, generate `TradeExecution` events, handle partial fills, calculate maker/taker tiered trading fees, and trigger asynchronous ledger settlement.
- Implement `StopOrderTriggerEngine` listening to real-time price tick updates to automatically trigger conditional stop and take-profit orders into the matching book.

###   Step 4: Develop Real-Time Market Data Feeds, Order Book Depth, and User Streams
The platform provides professional real-time market data streaming (L2 depth, ticker, trades, klines) and Binance-style private user data streams with listenKey authentication.

- Build `OrderBookSnapshotManager` and `DepthDiffPublisher` to generate level 2 order book snapshots (top 5/10/20 levels) and incremental delta updates over WebSocket (`/ws/market/depth/{symbol}`).
- Implement real-time Candlestick (OHLCV) aggregation engine generating 1m, 5m, 15m, 1h, and 1d bars from matched trades with persistent Redis and DB time-series caching.
- Implement Private User Stream Gateway (`/ws/user`) using ephemeral `listenKey` credentials with keep-alive pings to stream real-time execution reports, order state changes, and balance updates.
- Refactor `PriceWebSocketController` and `ExchangeStreamService` to handle unified multiplexed WebSocket connections.

###   Step 5: Set Up Production Infrastructure, Observability, and Database Migrations
The backend is equipped with Flyway database versioning, asynchronous event decoupling, structured logging, and Prometheus/Grafana metrics monitoring.

- Integrate Flyway database migration scripts (`src/main/resources/db/migration/`) replacing `ddl-auto: update` for deterministic, production-safe schema evolution.
- Implement internal event-driven messaging (Spring Events / Redis Streams / Kafka abstraction) to decouple matching engine execution from database persistence and push notifications.
- Configure Spring Boot Actuator, Micrometer, and Prometheus endpoints tracking order matching latency (P95/P99), active WebSocket connections, and matching throughput.
- Add comprehensive unit, integration, and concurrency tests using Testcontainers (MySQL, Redis) simulating concurrent order placement and balance lock race conditions.