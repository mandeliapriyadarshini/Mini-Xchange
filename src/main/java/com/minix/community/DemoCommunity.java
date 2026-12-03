package com.minix.community;

import com.minix.data.Storage;
import com.minix.engine.MatchingEngine;
import com.minix.exceptions.ExchangeException;
import com.minix.model.FollowStatus;
import com.minix.model.HumanTrader;
import com.minix.model.MarketOrder;
import com.minix.model.Side;
import com.minix.model.Stock;
import com.minix.model.Trade;
import com.minix.model.Trader;
import com.minix.model.Visibility;
import com.minix.service.AuthService;
import com.minix.service.SocialService;

import java.util.List;
import java.util.Random;

/**
 * Ten demo traders, so the Community page has real portfolios to look at from the start.
 *
 * They are NORMAL user accounts (HumanTrader, saved in the database, password "demo1234"),
 * so you can even log in as one of them during the demo. What makes them special:
 *   1. setUp()  - the first time the database is created, each one gets a profile and a
 *                 few hours of trade history made by its strategy, and they follow each other.
 *   2. run()    - on a background thread, every few seconds one of them makes a real trade
 *                 through the matching engine, so the Community feed keeps moving.
 *                 The private ones also accept follow requests after a few seconds,
 *                 as if the person had tapped "Accept".
 */
public class DemoCommunity implements Runnable {

    public static final String PASSWORD = "demo1234";

    /** Everything needed to create one demo trader. (Java record) */
    public record DemoUser(String username, String displayName, String bio, String color,
                           Visibility visibility, boolean showAmounts, TradingStrategy strategy) { }

    public static final List<DemoUser> USERS = List.of(
            new DemoUser("aisha_invests", "Aisha Khan",
                    "Long-term tech believer. AI, chips and cloud. Buy, hold, sleep well.",
                    "#4f8cff", Visibility.PUBLIC, true, new Strategies.SectorFocus(0.15, "Technology")),
            new DemoUser("rohan_trades", "Rohan Mehta",
                    "Momentum day trader. I buy what's moving and cut losers fast.",
                    "#ff7a45", Visibility.PUBLIC, true, new Strategies.Momentum()),
            new DemoUser("sara_greenenergy", "Sara Al Mansoori",
                    "Betting on the energy transition: solar, wind, batteries.",
                    "#22c55e", Visibility.PUBLIC, true, new Strategies.SectorFocus(0.2, "Energy")),
            new DemoUser("value_vikram", "Vikram Iyer",
                    "Contrarian. When everyone panics, I go shopping.",
                    "#eab308", Visibility.PUBLIC, true, new Strategies.Contrarian()),
            new DemoUser("dubai_dividends", "Omar Haddad",
                    "Real estate and banks. Slow and steady wins the race.",
                    "#14b8a6", Visibility.PUBLIC, true, new Strategies.SectorFocus(0.12, "Real Estate", "Finance")),
            new DemoUser("health_hana", "Hana Yusuf",
                    "Med student investing in what I study. I share percentages, not amounts.",
                    "#ec4899", Visibility.PUBLIC, false, new Strategies.SectorFocus(0.2, "Healthcare")),
            new DemoUser("kabir_fintech", "Kabir Shah",
                    "Fintech nerd. Payments, wallets and anything blockchain.",
                    "#a855f7", Visibility.PUBLIC, true, new Strategies.SectorFocus(0.3, "Finance", "Technology")),
            new DemoUser("zara_global", "Zara Pinto",
                    "A bit of every sector. Boring is beautiful.",
                    "#06b6d4", Visibility.PUBLIC, true, new Strategies.Diversified()),
            new DemoUser("quiet_quant", "Leo Fernandes",
                    "Quant strategies. Send a request if you want to see the numbers.",
                    "#94a3b8", Visibility.PRIVATE, true, new Strategies.Momentum()),
            new DemoUser("meera_m", "Meera Nair",
                    "Shopping, games and streaming: I invest in what I use.",
                    "#f43f5e", Visibility.PRIVATE, true, new Strategies.SectorFocus(0.25, "Consumer", "Telecom & Media"))
    );

    private final AuthService auth;
    private final Storage storage;
    private final MatchingEngine engine;
    private final SocialService social;
    private final Random random = new Random(7);
    private volatile boolean running = true;

    /** Stands in for "the market" as the other side of the made-up history trades. */
    private final Trader historyCounterparty = new Trader(-100, "Bot-Alpha", 0) {
        // ANONYMOUS CLASS: a one-off subclass of the abstract Trader, written inline
        @Override
        public boolean isBot() {
            return true;
        }
    };

    public DemoCommunity(AuthService auth, Storage storage, MatchingEngine engine, SocialService social) {
        this.auth = auth;
        this.storage = storage;
        this.engine = engine;
        this.social = social;
    }

    /** Creates the demo traders that do not exist yet. Safe to call on every start. */
    public int setUp() throws ExchangeException {
        int created = 0;
        for (DemoUser u : USERS) {
            if (storage.findUser(u.username()) != null) continue;
            auth.createAccount(u.username(), PASSWORD);
            HumanTrader trader = auth.trader(u.username());
            storage.updateProfile(trader.getId(), u.displayName(), u.bio(), u.color(), u.visibility(), u.showAmounts());
            createHistory(trader, u.strategy());
            created++;
        }
        if (created > 0) createFollows();
        return created;
    }

    /**
     * Lets the strategy "trade" at random moments over the past few hours, at the prices of
     * those moments (from the candles), and saves each trade, as if it had really happened.
     */
    private void createHistory(HumanTrader trader, TradingStrategy strategy) {
        List<Stock> stocks = engine.getStocks();
        long now = System.currentTimeMillis();
        long time = now - 3 * 3600_000L;
        while (true) {
            time += 3 * 60_000 + random.nextInt(6 * 60_000);   // every 3 to 9 minutes
            if (time > now - 60_000) break;
            TradingStrategy.Decision d = strategy.decide(trader, MarketView.at(stocks, time), random);
            if (d == null) continue;
            Stock stock = BaseStrategy.find(MarketView.live(stocks), d.symbol());
            double price = Math.round(stock.getPriceAt(time) * 100.0) / 100.0;
            boolean buy = d.side() == Side.BUY;
            if (buy && d.quantity() * price > trader.getAvailableCash()) continue;
            if (buy) trader.applyBuy(d.symbol(), d.quantity(), price);
            else trader.applySell(d.symbol(), d.quantity(), price);
            Trader buyer = buy ? trader : historyCounterparty;
            Trader seller = buy ? historyCounterparty : trader;
            storage.saveTrade(new Trade(0, d.symbol(), price, d.quantity(), buyer, seller, d.side(), time));
        }
        storage.saveTraderState(trader);
    }

    /** Each demo trader follows a few of the others, so follower counts are not all zero. */
    private void createFollows() throws ExchangeException {
        for (DemoUser u : USERS) {
            HumanTrader follower = auth.trader(u.username());
            for (DemoUser other : USERS) {
                if (other == u || random.nextDouble() > 0.45) continue;
                storage.saveFollow(follower.getId(), auth.trader(other.username()).getId(), FollowStatus.ACCEPTED);
            }
        }
    }

    /** The background thread: one real trade every few seconds, by a random demo trader. */
    @Override
    public void run() {
        while (running) {
            try {
                Thread.sleep(5_000 + random.nextInt(8_000));
                tradeOnce();
                acceptRequests();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                running = false;
            } catch (RuntimeException | ExchangeException e) {
                // a rejected order (e.g. no sellers right now) is normal: try again next time
            }
        }
    }

    private void tradeOnce() throws ExchangeException {
        DemoUser u = USERS.get(random.nextInt(USERS.size()));
        HumanTrader trader = auth.trader(u.username());
        TradingStrategy.Decision d = u.strategy().decide(trader, MarketView.live(engine.getStocks()), random);
        if (d != null) {
            engine.placeOrder(new MarketOrder(trader, d.symbol(), d.side(), d.quantity()));
        }
    }

    /** The private demo traders accept any follow request waiting for them. */
    private void acceptRequests() throws ExchangeException {
        for (DemoUser u : USERS) {
            if (u.visibility() == Visibility.PRIVATE) {
                social.acceptAllPending(auth.trader(u.username()));
            }
        }
    }

    public void stop() {
        running = false;
    }
}
