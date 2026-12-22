# Trading Platform Backend

Spring Boot backend for a cryptocurrency trading platform. The API supports authentication, user profiles, wallet operations, market and limit orders, portfolio tracking, coin market data, and real-time price updates over WebSocket/STOMP.

## Features

- JWT-based authentication and protected API routes.
- User registration, sign-in, password reset OTP flow, and optional two-factor authentication.
- Wallet with trading-style balances:
  - `availableBalance`: funds available for withdrawal or new orders.
  - `lockedBalance`: funds reserved for pending limit buy orders.
  - `totalBalance`: available plus locked funds.
- Wallet deposits, withdrawals, and transaction history.
- Market buy/sell and limit buy/sell order flows.
- Pending order cancellation.
- Portfolio summary with holdings and PnL data.
- Coin list, detail, market chart, kline, search, trending, and top market-cap endpoints.
- Binance price streaming and STOMP WebSocket price publishing.
- Redis-backed coin/price caching with fallback behavior when Redis is unavailable.

## Tech Stack

- Java 17
- Spring Boot 4
- Spring MVC
- Spring Security and OAuth2 Resource Server JWT
- Spring Data JPA
- MySQL
- Redis
- WebSocket/STOMP
- Maven Wrapper
- Lombok
- H2 for tests

## Project Structure

```text
src/main/java/com/phuocnt/trading_platform_be
├── config          # Spring, security, Redis, WebSocket, app initialization
├── controller      # REST and WebSocket controllers
├── dto             # Request and response DTOs
├── entity          # JPA entities
├── enums           # Domain enums
├── exception       # API exception handling
├── mapper          # Entity-to-response mappers
├── repository      # Spring Data repositories
├── scheduler       # Scheduled coin sync and limit-order execution
├── security        # JWT service
├── service         # Service interfaces and implementations
└── utils           # Shared utility classes
```

## Requirements

- JDK 17+
- MySQL 8+
- Redis 6+ recommended
- Maven is optional because the repository includes `mvnw.cmd` and `mvnw`

## Environment Variables

The app reads configuration from environment variables and `.env` through `spring-dotenv`.

| Variable | Default | Description |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP server port |
| `DB_HOST` | `localhost` | MySQL host |
| `DB_PORT` | `3306` | MySQL port |
| `DB_NAME` | `trading_platform_db` | MySQL database name |
| `DB_USERNAME` | required | MySQL username |
| `DB_PASSWORD` | required | MySQL password |
| `JWT_SECRET_KEY` | required | Secret key used to sign JWT tokens |
| `MAIL_HOST` | `smtp.gmail.com` | SMTP host |
| `MAIL_PORT` | `587` | SMTP port |
| `MAIL_USERNAME` | required for email OTP | SMTP username |
| `MAIL_PASSWORD` | required for email OTP | SMTP password/app password |
| `REDIS_HOST` | `localhost` | Redis host |
| `REDIS_PORT` | `6379` | Redis port |
| `REDIS_PASSWORD` | empty | Redis password |
| `COINGECKO_BASE_URL` | `https://api.coingecko.com/api/v3` | CoinGecko API base URL |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Comma-separated frontend addresses |
| `BINANCE_STREAM_ENABLED` | `true` | Enable Binance WebSocket stream |

Example `.env`:

```env
SERVER_PORT=8080
DB_HOST=localhost
DB_PORT=3306
DB_NAME=trading_platform_db
DB_USERNAME=root
DB_PASSWORD=your_password
JWT_SECRET_KEY=replace_with_a_long_random_secret
MAIL_USERNAME=your_email@gmail.com
MAIL_PASSWORD=your_app_password
REDIS_HOST=localhost
REDIS_PORT=6379
REDIS_PASSWORD=
BINANCE_STREAM_ENABLED=true
```

## Database Setup

Create the MySQL database before starting the app:

```sql
CREATE DATABASE trading_platform_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

Hibernate is configured with:

```yaml
spring.jpa.hibernate.ddl-auto: update
```

This is convenient for local development. For production, prefer explicit migration tooling such as Flyway or Liquibase.

## Run Locally

Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

macOS/Linux:

```bash
./mvnw spring-boot:run
```

The API runs at:

```text
http://localhost:8080/api
```

## Build and Test

Compile without running tests:

```powershell
.\mvnw.cmd -DskipTests compile
```

Run all tests:

```powershell
.\mvnw.cmd test
```

Run a specific test class:

```powershell
.\mvnw.cmd -Dtest=WalletTest test
```

## Authentication

Most user, wallet, order, and portfolio endpoints require a JWT bearer token:

```http
Authorization: Bearer <access_token>
```

### Auth Endpoints

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/api/auth/signup` | Register a new user |
| `POST` | `/api/auth/signin` | Sign in with email and password |
| `POST` | `/api/auth/two-factor/otp/{otp}?id={sessionId}` | Verify two-factor OTP |
| `POST` | `/api/auth/reset-password/send-otp` | Send reset-password OTP |
| `POST` | `/api/auth/reset-password/verify-otp?id={sessionId}` | Verify OTP and update password |

Example sign-in request:

```json
{
  "email": "user@example.com",
  "password": "password123"
}
```

## API Overview

### User

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/user/profile` | Get current user profile |
| `POST` | `/api/user/verification/{verificationType}/send-otp` | Send verification OTP |
| `PATCH` | `/api/user/enable-two-factor/verify-otp/{otp}` | Enable two-factor authentication |

### Wallet

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/wallet` | Get wallet balances |
| `POST` | `/api/wallet/deposit?amount={amount}` | Deposit funds into available balance |
| `POST` | `/api/wallet/withdraw?amount={amount}` | Withdraw from available balance |
| `GET` | `/api/wallet/transactions` | Get wallet transaction history |

Wallet response includes:

```json
{
  "walletId": 1,
  "balance": "1000.0000",
  "availableBalance": "900.0000",
  "lockedBalance": "100.0000",
  "totalBalance": "1000.0000",
  "currency": "USD"
}
```

### Orders

| Method | Path | Description |
| --- | --- | --- |
| `POST` | `/api/orders/buy` | Place a market or limit buy order |
| `POST` | `/api/orders/sell` | Place a market or limit sell order |
| `DELETE` | `/api/orders/{orderId}/cancel` | Cancel a pending order |
| `GET` | `/api/orders?page={page}&size={size}` | Get order history, newest first (default page 0, size 100, max 200) |
| `GET` | `/api/orders/pending` | Get pending orders |

Market order request:

```json
{
  "coinId": "bitcoin",
  "quantity": 0.001,
  "mode": "MARKET"
}
```

Limit order request:

```json
{
  "coinId": "bitcoin",
  "quantity": 0.001,
  "mode": "LIMIT",
  "limitPrice": 60000
}
```

### Portfolio

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/portfolio` | Get portfolio summary and holdings |

### Coins

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/coins?page={page}` | Get paginated coin list |
| `GET` | `/api/coins/{coinId}` | Get coin detail |
| `GET` | `/api/coins/{coinId}/chart?days={days}` | Get market chart data |
| `GET` | `/api/coins/{coinId}/klines?interval={interval}&limit={limit}` | Get kline/candlestick data |
| `GET` | `/api/coins/search?keyword={keyword}` | Search coins |
| `GET` | `/api/coins/top50` | Get top 50 coins by market cap rank |
| `GET` | `/api/coins/trending` | Get trending coins |

## Trading and Wallet Rules

- Deposit increases `availableBalance` only.
- Withdraw uses `availableBalance` only and never uses locked funds.
- Market buy debits the executed cost from `availableBalance`.
- Limit buy locks `limitPrice * quantity` when the order is placed.
- Cancelling a pending limit buy unlocks the reserved amount.
- Executing a pending limit buy consumes locked funds and refunds any difference when the executed price is lower than the limit price.
- Orders are only filled at a price less than 60 seconds old (`trading.price.max-age`). Without one, market orders are rejected and limit orders wait.
- Limit buy execution does not debit `availableBalance` again because funds were already locked at placement time.

## WebSocket

STOMP endpoints:

```text
/api/ws
/api/ws-raw
```

Application destination prefix:

```text
/app
```

Simple broker topic prefix:

```text
/topic
```

Request the current price of one coin (the reply goes only to the sender, on `/user/queue/prices`):

```text
SEND /app/subscribe/bitcoin
```

Clients may only send to `/app/**` and subscribe to `/topic/**` and `/user/queue/**`. Anything else is dropped.

Clients can subscribe to server-published topics under `/topic`, depending on the current `PricePublisher` implementation.

## Notes

- Redis is recommended for live price and coin cache features. Some service paths include fallback behavior when Redis is unavailable.
- Binance streaming can be disabled for local development by setting `BINANCE_STREAM_ENABLED=false`.
- This backend is intended for simulated trading logic and portfolio tracking. It does not place real exchange orders.
