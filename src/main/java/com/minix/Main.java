package com.minix;

import com.minix.community.DemoCommunity;
import com.minix.data.CsvExporter;
import com.minix.data.HistorySeeder;
import com.minix.data.InMemoryStorage;
import com.minix.data.PersistenceListener;
import com.minix.data.SqliteStorage;
import com.minix.data.StockLoader;
import com.minix.data.Storage;
import com.minix.engine.MatchingEngine;
import com.minix.model.BotTrader;
import com.minix.model.Stock;
import com.minix.service.AlertService;
import com.minix.service.AuthService;
import com.minix.service.BankService;
import com.minix.service.PortfolioService;
import com.minix.service.SocialService;
import com.minix.web.ApiHandler;
import com.minix.web.LiveFeed;
import com.minix.web.StaticFileHandler;
import com.minix.web.WebServer;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starts Mini-Xchange. Wires every module together:
 *
 *   storage -> engine -> listeners (database, live feed, alerts) -> bots
 *           -> services (auth, portfolio, community) -> demo traders -> web server
 *
 * Run it, then open http://localhost:7070 in a browser.
 */
public class Main {

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "7070"));
        Path dataDir = Path.of("data");

        // 1. Storage: the real SQLite database, or memory if the driver jar is missing
        Storage storage = SqliteStorage.isDriverAvailable()
                ? new SqliteStorage(dataDir.resolve("exchange.db"))
                : new InMemoryStorage();
        storage.init();

        // 2. The exchange itself, with the companies read from data/stocks.csv
        MatchingEngine engine = new MatchingEngine();
        List<Stock> stocks = StockLoader.load(dataDir.resolve("stocks.csv"));
        HistorySeeder.seed(stocks, 3.5);   // a few hours of simulated past candles for the charts
        for (Stock s : stocks) engine.addStock(s);

        // 3. Listeners: save trades, and push them to browsers
        engine.addListener(new PersistenceListener(storage));
        LiveFeed liveFeed = new LiveFeed(engine);
        engine.addListener(liveFeed);
        liveFeed.start();

        // 4. Bots: fill the order books, then trade on their own threads
        Map<String, Double> fairValues = new ConcurrentHashMap<>();   // shared by all bots
        BotTrader[] bots = {
                new BotTrader(-1, "Bot-Alpha", engine, 11, fairValues),
                new BotTrader(-2, "Bot-Beta", engine, 22, fairValues),
                new BotTrader(-3, "Bot-Gamma", engine, 33, fairValues),
                new BotTrader(-4, "Bot-Delta", engine, 44, fairValues)
        };
        for (BotTrader bot : bots) {
            bot.seedLiquidity();
            Thread t = new Thread(bot, bot.getUsername());
            t.setDaemon(true);   // daemon: the thread stops automatically when the program ends
            t.start();
        }

        // 5. Services: accounts, price alerts (a third TradeListener), portfolios, community
        AuthService auth = new AuthService(storage);
        AlertService alerts = new AlertService(storage, engine);
        engine.addListener(alerts);
        PortfolioService portfolios = new PortfolioService(engine, storage);
        SocialService social = new SocialService(storage, auth, portfolios);
        BankService bank = new BankService(storage, engine);   // the simulated bank account

        // 6. Demo traders for the Community page (created once, then they trade every few seconds)
        DemoCommunity community = new DemoCommunity(auth, storage, engine, social);
        int created = community.setUp();
        Thread communityThread = new Thread(community, "demo-community");
        communityThread.setDaemon(true);
        communityThread.start();

        // 7. Website
        ApiHandler api = new ApiHandler(engine, auth, storage, new CsvExporter(dataDir.resolve("exports")),
                portfolios, alerts, social, bank);
        WebServer server = new WebServer(port, api, liveFeed, new StaticFileHandler());
        server.start();

        System.out.println("==============================================");
        System.out.println("  Mini-Xchange is running");
        System.out.println("  Open  http://localhost:" + port + "  in your browser");
        System.out.println("  Storage: " + storage.describe());
        System.out.println("  Stocks : " + stocks.size() + " listed, " + bots.length + " bots trading");
        System.out.println("  Community: " + DemoCommunity.USERS.size() + " demo traders"
                + (created > 0 ? " (" + created + " created now)" : "") + ", password '" + DemoCommunity.PASSWORD + "'");
        System.out.println("  Press Ctrl+C to stop");
        System.out.println("==============================================");
    }
}
