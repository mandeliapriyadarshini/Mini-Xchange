# Mini-Xchange: viva walkthrough

Read this together as a team. Every member should be able to explain all of it, not only their own part.

## 1. The idea in one paragraph

A stock exchange is a matchmaker. Buyers say the most they will pay, sellers say the least they will accept. The exchange keeps both lists sorted and, whenever a buyer's price is at least a seller's price, it makes a trade. The "share price" is simply the price of the last trade: nobody sets it.

## 2. Key terms

- **Order book:** for each stock, a list of waiting buy orders (*bids*) and waiting sell orders (*asks*).
- **Limit order:** "Buy 10 at 100 or less." Waits in the book if it cannot trade now.
- **Market order:** "Buy 10 now at the best price available." Never waits; any unfilled part is cancelled.
- **Price-time priority:** the best price trades first; between equal prices, the earliest order trades first.
- **Spread:** gap between the best ask and the best bid.
- **Reservation:** when you place a limit buy, its cost is locked so you cannot spend the same money twice.

## 3. What happens when someone clicks "Buy"

1. **Browser** (`app.js`, `submitOrder`) sends `POST /api/orders` with `symbol, side, type, quantity, price` and the login token.
2. **ApiHandler** finds the logged-in `HumanTrader` from the token (`AuthService.authenticate`), then creates a `LimitOrder` or `MarketOrder`. This is the only place that knows which subclass is used.
3. **MatchingEngine.placeOrder** (synchronized, so only one thread at a time):
   1. `order.validate()`: quantity > 0, price > 0, stock chosen. Throws `InvalidOrderException`.
   2. `checkAndReserve()`: enough cash? Throws `InsufficientFundsException`. Enough shares to sell? Throws `InsufficientSharesException`. For limit orders, cash or shares are reserved.
   3. `match()`: **the matching loop** (section 4).
   4. Leftover: a limit order is added to the `OrderBook`; a market order is cancelled.
4. For every trade, `execute()` moves cash and shares between both traders, updates the stock price, and calls every **TradeListener**:
   - `PersistenceListener` saves the trade and both humans' balances to SQLite.
   - `LiveFeed` queues the trade for the next broadcast.
5. **ApiHandler** returns an `OrderResult` as JSON ("Filled: 10 DSRT at avg 182.51"), which the page shows as a pop-up.
6. Within half a second, **LiveFeed** pushes new prices, order books and trades to *every* open browser.

If any exception is thrown in step 3, nothing has changed yet. `ApiHandler` catches it and returns `{"error": "..."}` with status 400, and the page shows the message in red.

## 4. The matching loop (the most likely viva question)

```java
while (incoming.getRemaining() > 0 && !opposite.isEmpty()) {
    Order best = opposite.peek();              // best order on the other side
    if (!incoming.crosses(best)) break;        // prices don't meet: stop
    int qty = Math.min(incoming.getRemaining(), best.getRemaining());
    double price = best.getLimitPrice();       // resting order sets the price
    trades.add(execute(incoming, best, qty, price, stock));
    if (best.getRemaining() == 0) opposite.poll();   // fully filled: remove it
}
```

**Worked example.** Sellers waiting: 5 @ 101, 5 @ 103. You send a market buy for 7.
- Loop 1: best = 5 @ 101. A market buy crosses everything. Trade 5 @ 101. That seller is now empty, so `poll()`.
- Loop 2: best = 5 @ 103. Trade 2 @ 103. The seller keeps 3.
- You still want 0, so stop. Average price = (5×101 + 2×103) / 7 = 101.57.

**Why does a market order need no special code?** `MarketOrder.getLimitPrice()` returns `Double.MAX_VALUE` for a buy and `0` for a sell, so `crosses()` is always true. That is polymorphism at work.

**Why does the resting order set the price?** It was in the book first and publicly offered that price; the newcomer accepted it. Real exchanges work the same way.

## 5. How the order book stays sorted

`OrderBook` has two `PriorityQueue<Order>` objects with different `Comparator`s:

```java
BID_ORDER = comparingDouble(Order::getLimitPrice).reversed().thenComparingLong(Order::getId);
ASK_ORDER = comparingDouble(Order::getLimitPrice).thenComparingLong(Order::getId);
```

`peek()` always returns the best order. Ties are broken by `id`. Ids come from a shared `AtomicLong` counter, so a smaller id means an earlier order, which gives time priority.

*Trap question:* "Is a PriorityQueue sorted when you loop over it?" No. Only the head is guaranteed. That's why `sortedBids()` copies it to a list and sorts it before display.

## 6. Module by module

| Package | What it does | Concepts to mention |
|---|---|---|
| `model` | Data classes: orders, traders, stocks, trades | inheritance, abstract classes, overriding, enums, encapsulation |
| `engine` | `MatchingEngine` and `OrderBook` | PriorityQueue, Comparator, synchronized, observer pattern |
| `exceptions` | Custom exceptions | checked vs unchecked, exception hierarchy |
| `data` | `Storage` interface; SQLite and in-memory versions; CSV; stock file; `HistorySeeder` | interfaces, JDBC, PreparedStatement, transactions, migrations, file I/O, StringTokenizer |
| `service` | Login, price alerts, portfolio maths, following and privacy | hashing, UUID tokens, ConcurrentHashMap, observer pattern, recursion |
| `community` | The ten demo traders and their strategies | abstract class, template method, interface, anonymous class, threads |
| `web` | HTTP server, API routes, live feed | HttpServer, handlers, Server-Sent Events, thread pool |
| `util` | Small JSON writer | recursion, interface |

## 7. Threads in the program

1. **Main thread:** sets everything up, then ends.
2. **Four bots (Alpha, Beta, Gamma, Delta):** each runs `BotTrader.run()`, a loop that sleeps 0.3–0.9 s and places three orders.
3. **demo-community thread:** `DemoCommunity.run()`; every 5–13 s one of the ten demo traders makes a real trade, and the private ones accept follow requests.
4. **HTTP worker threads:** a cached thread pool; each browser request runs on one of them.
5. **live-feed thread:** a `ScheduledExecutorService` that broadcasts every 500 ms.

They all call the engine, which is why its methods are `synchronized`. Without that, two threads could fill the same order twice or break a `PriorityQueue`.

## 8. Database design

```
bank_accounts  (user_id PK FK, bank_name, nickname, last_four, balance, linked_at)
bank_transfers (id PK, user_id FK, type DEPOSIT|WITHDRAWAL, amount, bank_name, time)
users         (id PK, username UNIQUE, password_hash, cash, created_at,
               display_name, bio, avatar_color, visibility, show_amounts, joined_at)
holdings      (user_id FK → users.id, symbol, quantity, avg_price,  PK(user_id, symbol))
trades        (id PK, symbol, price, quantity, buyer, seller, buyer_id, seller_id, time)
watchlist     (user_id FK, symbol, added_at,  PK(user_id, symbol))
alerts        (id PK, user_id FK, symbol, condition, target, created_at, triggered_at, triggered_price)
notifications (id PK, user_id FK, type, message, time, is_read)
follows       (follower_id FK, followee_id FK, status PENDING|ACCEPTED, time,  PK(follower_id, followee_id))
```

- Bots are not stored in `users`, so a bot's `buyer_id` / `seller_id` is NULL.
- `saveTraderState` uses a **transaction**: update cash, delete old holdings, insert new ones, then `commit()`, or `rollback()` if anything fails.
- `PreparedStatement` with `?` placeholders prevents SQL injection.
- Open orders are kept in memory only, so they disappear when the server restarts. Cash, holdings, trade history, watchlists, alerts and follows are kept.
- **Migration:** `SqliteStorage.addColumnIfMissing` reads `PRAGMA table_info(users)` and runs `ALTER TABLE ... ADD COLUMN` only for missing columns, so a database from the first version keeps working.
- `follows` uses an **UPSERT** (`INSERT ... ON CONFLICT DO UPDATE`) and `findFollowers` uses a **JOIN** on `users` twice to get both usernames in one query.
- Candles are **not** stored. They live in memory inside each `Stock` and start from simulated history (`HistorySeeder`) every time the server starts.

`Storage` is an interface with two implementations. `Main` picks `SqliteStorage` when the driver is available, otherwise `InMemoryStorage`. The tests and the engine never know which one is in use.

## 9. Likely viva questions

- **Difference between an abstract class and an interface here?** `Order` holds shared fields and code (id, quantity, `fill()`), so it is abstract. `TradeListener` is only a contract with no shared state, so it is an interface, and unrelated classes (`LiveFeed`, `PersistenceListener`) can both implement it.
- **Why custom exceptions instead of returning false?** The message travels with the error, Java forces callers to handle it (checked), and the web layer catches all of them in one place.
- **Why is `DataAccessException` unchecked?** A broken database is not something the user can fix by changing their input.
- **What if two people buy the last shares at the same moment?** `placeOrder` is synchronized, so one finishes before the other starts. The second sees no sellers left.
- **Why reserve cash for limit orders?** Otherwise you could place ten orders that each fit your balance but together cost ten times more.
- **How do prices change?** Only through trades. `Stock.recordTrade()` sets `lastPrice` to the trade price.
- **What does the bot do?** It extends `Trader` and implements `Runnable`. Every 0.3–0.9 s it places three orders near the current price, leaning towards each stock's slowly wandering "fair value", so some stocks trend up and others down.
- **How does the browser get live updates?** It opens `/api/stream` with `EventSource`. The server keeps that connection open and writes a `data: {...}` line every 500 ms.

## 10. The newer features, explained

### Candlesticks
A **candle** summarises a slot of time: *open* (first trade), *high*, *low*, *close* (last trade) and *volume*. `Stock.recordTrade()` puts every trade into a 5-second `Candle`. Bigger candles (15 s, 1 min, 5 min) are **not stored**: `getCandles(interval, limit)` merges the 5-second ones on request (`Candle.absorb`: keep the first open, take the last close, widen high and low). So we store one series and can show four sizes. `HistorySeeder` makes a random-walk history for the three and a half hours before the server started, shifted so it ends exactly at the opening price, so charts are never empty.

### Price alerts
`AlertService implements TradeListener`, the same observer interface as `PersistenceListener` and `LiveFeed`. The engine calls `onTrade()` after every trade, and the service checks only the alerts for that stock (they are kept in a `Map<symbol, CopyOnWriteArrayList>`). `PriceAlert.check()` is `synchronized` so two threads can never fire the same alert twice. `AlertCondition` is an **enum with an abstract method**: `ABOVE.isMet()` is `price >= target`, `BELOW.isMet()` is `price <= target`, so there is no if/else anywhere.

### Portfolio page
- **Value over time** (`PortfolioService.valueHistory`): we only know today's cash and shares, so we walk **backwards** through the trade history, undoing each trade (a BUY gives the cash back and removes the shares), and value the shares at each moment using `Stock.getPriceAt()`.
- **Realised profit** (`analytics`): we replay the trades **forwards**, keeping the average buy price like `Trader.applyBuy` does. Each SELL then has a known profit of (sell price − average price) × quantity.
- **Unrealised profit** is (last price − average price) × quantity for what you still hold.

### Community and privacy
`Visibility` is an **enum with abstract methods**: `PUBLIC`, `PRIVATE` and `ONLY_ME` each implement `canView()` and `followNeedsApproval()`. `SocialService.canView()` is the one place that decides if someone may see a portfolio, and the **server refuses to send** the portfolio otherwise (hiding it in the browser would not be real privacy). With "show rupee amounts" off, `stripAmounts()` **recursively** removes every rupee or share-count key from the data before it leaves the server, so only percentages remain.

### Demo traders
`DemoCommunity` creates ten ordinary user accounts. Each has a `TradingStrategy` (interface). `BaseStrategy` is an abstract class whose `decide()` method is `final` (the **template method pattern**): it fixes the recipe "sometimes sell, otherwise buy a sensible amount", and the subclasses (`SectorFocus`, `Momentum`, `Contrarian`, `Diversified`) only decide *which* stock. `MarketView` lets the same strategy code run on live prices (`live()`) or on past prices (`at(time)`), which is how their history is created the first time.

### Simulated bank account
`BankService` lets a user link one of five **made-up** banks (no real details are ever asked for; the last four digits are random) and move play money with `TransferType.DEPOSIT` or `WITHDRAWAL`, another **enum with an abstract method** (`apply()`). A transfer changes three things: the trader's cash, the bank balance, and a new row in `bank_transfers`. `SqliteStorage.saveTransfer` does all three in **one transaction**, so they happen together or not at all. Cash locked by open buy orders cannot be withdrawn (`Trader.withdrawCash` only uses *available* cash).

Because money can be added, profit is measured against the **money put in** = ₹1,00,000 + deposits − withdrawals (`PortfolioService.netInvested`, added up in SQL with `SUM(CASE WHEN type = 'DEPOSIT' THEN amount ELSE -amount END)`). So depositing ₹50,000 adds ₹50,000 to both the value and the money put in, and the profit stays the same.

### More viva questions
- **Why is a deposit not profit?** Profit = value − money put in, and a deposit raises both by the same amount.
- **Why a transaction for a transfer?** If the program crashed after taking money from the bank but before adding it to cash, money would disappear. A transaction makes the three updates all-or-nothing.
- **Why store 5-second candles only?** One source of truth. Any bigger size is a merge, so the sizes can never disagree.
- **Why is alert checking in a listener, not in the web code?** The alert must fire even if nobody has the page open, and the engine already notifies listeners after every trade.
- **Why enums with abstract methods?** Each option carries its own behaviour, so adding a new visibility needs no change anywhere else, and the compiler forces every constant to implement the method.
- **Why is the template method `final`?** So a subclass can change *which* stock is picked but cannot break the overall rules (for example, selling shares that are already reserved).
- **How is privacy enforced?** In `SocialService`, on the server. The API simply does not include the data.
- **What is a migration?** Changing an existing database's structure without losing data. Here, adding the new profile columns to a `users` table that already has rows.

## 11. Future work (for the report)

- Use `BigDecimal` for money instead of `double`, to avoid rounding errors
- Stop-loss orders (a third `Order` subclass)
- Persist open orders so they survive a restart
- Smarter bots (market-making), and stop-loss alerts that place an order automatically
- Store candles in the database so charts keep their history across restarts
- Comments and likes on trades, and a "copy this portfolio" button
- Deploy online with HTTPS and proper password salting (bcrypt)
