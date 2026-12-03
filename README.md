# Mini-Xchange

A mini stock exchange simulator (paper trading) built in Java for the Object Oriented Programming course project.

Users register, receive ₹1,00,000 of virtual cash, and trade **55 fictional companies** through a website. A **matching engine** written in Java pairs buyers with sellers using price-time priority, **bot traders** running on background threads keep prices moving, and everything is saved to an **SQLite database** through JDBC. A **community** of traders can follow each other and look at each other's portfolios, with Instagram-style privacy settings.

## Features

**Trading**
- 55 companies in 8 sectors, loaded from `data/stocks.csv`
- Live **candlestick chart** with volume bars (5 s, 15 s, 1 min and 5 min candles), or a line chart
- Limit and market orders, partial fills, cancelling, a live order book (click a price to use it)
- Quick quantity buttons (10%, 25%, 50%, Max of what you can afford or own)
- **Market map**: every company as a tile coloured by its move, grouped by sector, with top gainers, fallers and most traded

**Your money**
- **Watchlist**: star any stock; filter the market list to your watchlist
- **Price alerts**: "tell me when BYTE rises above 430". Checked by the server on every trade, so they work while you are logged out. Alerts show as dashed lines on the chart.
- **Notifications** bell for alerts and follow activity
- **Portfolio dashboard**: value over time, allocation by sector, realised vs unrealised profit, win rate, best and worst holding, most traded stock
- Trade history with **CSV export**

**Simulated bank account**
- Link one of five made-up banks (₹5,00,000 of play money) and move money between it and your trading cash
- Never asks for real bank details: the account number is generated
- Returns are measured on the money you actually put in (₹1,00,000 + deposits − withdrawals), so adding money never counts as profit

**Community**
- Discover traders, follow them, see a feed of their trades, and a leaderboard ranked by return
- Privacy per user: **Public** (anyone can see, follow is instant), **Private** (follows arrive as requests you accept or decline), **Only me** (hidden from everyone)
- Option to share **percentages only**: others see weights and % profit, never rupee amounts (enforced by the server)
- **10 demo traders** with their own strategies (8 public, 2 private) who keep trading live

**Settings**
- Display name, bio, avatar colour, privacy, show-amounts switch, change password
- Night and day themes

## Tech stack

| Layer | Technology |
|---|---|
| Language | Java 17 |
| Web server | Java's built-in `com.sun.net.httpserver` (no framework) |
| Live updates | Server-Sent Events |
| Database | SQLite via JDBC (`sqlite-jdbc` driver) |
| Front end | HTML, CSS, JavaScript modules, [TradingView Lightweight Charts](https://github.com/tradingview/lightweight-charts) |
| Build | Maven |
| Tests | JUnit 4 (36 tests) |

The chart library and the fonts (Bricolage Grotesque, Figtree) are stored inside the project, so the site works **without internet** during the demo.

## How to run

**Requirements:** JDK 17 or newer, and Maven (IntelliJ IDEA includes Maven).

```bash
mvn package            # compiles, runs the tests, builds target/mini-xchange.jar
java -jar target/mini-xchange.jar
```

Then open **http://localhost:7070** and create an account.

**In IntelliJ:** File → Open → select the `Mini-Xchange` folder (it is detected as a Maven project). Then open `src/main/java/com/minix/Main.java` and click the green Run button.

Run only the tests with `mvn test`. To use a different port: `PORT=8080 java -jar target/mini-xchange.jar`

**Upgrading from the first version:** the existing `data/exchange.db` keeps working. New tables and columns are added automatically at startup. Delete the file if you want a completely fresh exchange.

### Demo accounts

All ten demo traders use the password **`demo1234`**:

| Username | Style | Privacy |
|---|---|---|
| `aisha_invests` | Technology, long term | Public |
| `rohan_trades` | Momentum day trader | Public |
| `sara_greenenergy` | Energy | Public |
| `value_vikram` | Contrarian (buys what fell) | Public |
| `dubai_dividends` | Real estate and banks | Public |
| `health_hana` | Healthcare, shares **% only** | Public |
| `kabir_fintech` | Finance and technology | Public |
| `zara_global` | A bit of everything | Public |
| `quiet_quant` | Momentum | **Private** |
| `meera_m` | Consumer and media | **Private** |

The two private demo traders accept follow requests automatically after a few seconds, as if the person had tapped "Accept".

### Demo tips
- Open the site in two browser windows (or on two laptops on the same Wi-Fi, using the host laptop's IP address). Log in as two different users and trade between them: the other window updates live.
- To show the follow-request flow by hand: make your account Private in Settings, then follow it from the second window and accept the request under Community → Followers and requests.
- To show an alert firing: set an alert a few paise away from the current price and wait a few seconds.
- Press `/` anywhere to search for a stock.

## Project structure

```
src/main/java/com/minix/
├── Main.java            starts and connects everything
├── model/               Order, LimitOrder, MarketOrder, Trader, HumanTrader, BotTrader,
│                        Stock, Candle, Trade, PriceAlert, Notification, UserProfile,
│                        BankAccount, BankTransfer, Side, OrderStatus, Visibility,
│                        AlertCondition, FollowStatus, TransferType,
│                        Tradable, Validatable
├── engine/              MatchingEngine, OrderBook, OrderResult, TradeListener
├── exceptions/          ExchangeException and its subclasses, DataAccessException
├── data/                Storage (interface), SqliteStorage, InMemoryStorage,
│                        PersistenceListener, CsvExporter, StockLoader, HistorySeeder, records
├── service/             AuthService, AlertService, PortfolioService, SocialService, BankService
├── community/           DemoCommunity, TradingStrategy, BaseStrategy, Strategies, MarketView
├── web/                 WebServer, ApiHandler, LiveFeed, StaticFileHandler, HttpUtil
└── util/                Json, JsonSerializable
src/main/resources/public/
├── index.html           login page (the skyline is drawn from a real stock's live candles)
├── app.html             the app shell
├── css/style.css
├── js/                  app.js (routing), core.js (helpers), live.js (price stream), markets.js,
│                        map.js, portfolio.js, community.js, bank.js, pages.js (alerts, history, settings)
├── vendor/              Lightweight Charts + licence
└── fonts/               Bricolage Grotesque, Figtree + licences
src/test/java/           MatchingEngineTest, StockCandleTest, AlertServiceTest, SocialServiceTest, BankServiceTest
data/stocks.csv          listed companies (edit to add your own)
docs/WALKTHROUGH.md      plain-English explanation for the viva
```

## OOP concepts used

| Concept | Where |
|---|---|
| Classes, objects, encapsulation | every model class: private fields, public getters |
| Inheritance | `Order` → `LimitOrder`, `MarketOrder`; `Trader` → `HumanTrader`, `BotTrader`; `BaseStrategy` → `SectorFocus`, `Momentum`, `Contrarian`, `Diversified`; exception hierarchy |
| Abstract classes | `Order`, `Trader`, `BaseStrategy` |
| Template method pattern | `BaseStrategy.decide()` is `final`; subclasses fill in `pickBuy()` / `pickSell()` |
| Polymorphism / overriding | `getLimitPrice()`, `canRestInBook()`, `validate()`, `isBot()`, `pickBuy()` |
| Enums with abstract methods | `Visibility.canView()`, `AlertCondition.isMet()`, `TransferType.apply()`: each constant has its own code |
| Interfaces | `TradeListener` (3 implementations), `Tradable`, `Validatable`, `Storage`, `TradingStrategy`, `MarketView`, `JsonSerializable` |
| Observer pattern | `MatchingEngine` notifies `PersistenceListener`, `LiveFeed` and `AlertService` after each trade |
| Anonymous classes, static factory methods | `MarketView.live()` / `MarketView.at()`, the history counterparty in `DemoCommunity` |
| Overloading | `Stock.recordTrade(price, qty)` and `recordTrade(price, qty, time)`; `Stock` constructors |
| Custom exceptions | `InsufficientFundsException`, `InsufficientSharesException`, `InvalidOrderException`, `InvalidRequestException`, `NotFoundException`, `AuthException`, `DataAccessException` |
| Collections | `PriorityQueue`, `HashMap`, `TreeMap`, `LinkedHashMap`, `HashSet`, `ArrayList`, `LinkedList`, `ArrayDeque`, `ConcurrentHashMap`, `CopyOnWriteArrayList` |
| Multithreading | 4 `BotTrader` threads, the `DemoCommunity` thread, `synchronized` engine and storage, `ScheduledExecutorService` live feed |
| Recursion | `Json.stringify`, `SocialService.stripAmounts` |
| File handling | `StockLoader` (read with `BufferedReader` + `StringTokenizer`), `CsvExporter` (write) |
| Database connectivity | `SqliteStorage`: JDBC, `PreparedStatement`, transactions (trades, bank transfers), JOINs, UPSERT, `SUM(CASE ...)`, migrations |
| Enums, records, lambdas, generics | `Side`, `UserRecord`, `Notification`, comparators, `Map<String, List<PriceAlert>>` |

## Screenshots

| | |
|---|---|
| ![Login](docs/screenshots/login.png) | ![Markets](docs/screenshots/market.png) |
| ![Market map](docs/screenshots/market-map.png) | ![Portfolio](docs/screenshots/portfolio.png) |
| ![Community](docs/screenshots/community.png) | ![A profile that shares % only](docs/screenshots/profile-percent-only.png) |

More in `docs/screenshots/`.

## Credits

Charts by [TradingView Lightweight Charts](https://www.tradingview.com/lightweight-charts/) (Apache 2.0). Fonts: Bricolage Grotesque and Figtree (SIL Open Font License). All companies, traders and money are fictional.
