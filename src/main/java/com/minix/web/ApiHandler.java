package com.minix.web;

import com.minix.data.CsvExporter;
import com.minix.data.Storage;
import com.minix.engine.MatchingEngine;
import com.minix.engine.OrderResult;
import com.minix.exceptions.AuthException;
import com.minix.exceptions.ExchangeException;
import com.minix.exceptions.InvalidOrderException;
import com.minix.exceptions.InvalidRequestException;
import com.minix.exceptions.NotFoundException;
import com.minix.model.AlertCondition;
import com.minix.model.BankAccount;
import com.minix.model.BankTransfer;
import com.minix.model.TransferType;
import com.minix.model.HumanTrader;
import com.minix.model.LimitOrder;
import com.minix.model.MarketOrder;
import com.minix.model.Notification;
import com.minix.model.Order;
import com.minix.model.Side;
import com.minix.model.Stock;
import com.minix.model.UserProfile;
import com.minix.service.AlertService;
import com.minix.service.AuthService;
import com.minix.service.BankService;
import com.minix.service.PortfolioService;
import com.minix.service.SocialService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The REST API used by the website's JavaScript. Every URL starting with /api/ arrives here.
 *
 * MARKET (no login needed)
 *   GET  /api/stocks                                  -> all stocks with prices and sectors
 *   GET  /api/orderbook     ?symbol=DSRT              -> waiting buyers and sellers
 *   GET  /api/candles       ?symbol=DSRT&interval=60  -> candlesticks (interval in seconds)
 * ACCOUNT
 *   POST /api/register, /api/login   username, password  -> token
 *   POST /api/logout
 *   GET  /api/me                                      -> my name, colour, unread notifications
 *   GET  /api/settings,  POST /api/settings           displayName, bio, color, visibility, showAmounts
 *   POST /api/settings/password      oldPassword, newPassword
 * TRADING & PORTFOLIO
 *   GET  /api/portfolio                               -> cash, holdings, profit/loss, sectors
 *   GET  /api/portfolio/analytics                     -> realised P/L, win rate, best/worst...
 *   GET  /api/portfolio/history     ?minutes=180      -> value over time
 *   GET  /api/orders,  POST /api/orders               symbol, side, type, quantity, price
 *   POST /api/orders/cancel          id
 *   GET  /api/mytrades,  GET /api/export ?token=...   -> history / CSV download
 * WATCHLIST, ALERTS, NOTIFICATIONS
 *   GET  /api/watchlist,  POST /api/watchlist/add, /api/watchlist/remove   symbol
 *   GET  /api/alerts,  POST /api/alerts               symbol, condition (ABOVE/BELOW), target
 *   POST /api/alerts/delete          id
 *   GET  /api/notifications ?after=ID,  POST /api/notifications/read
 * SIMULATED BANK ACCOUNT (pretend money only)
 *   GET  /api/bank                                    -> linked bank, balance, transfers, money put in
 *   POST /api/bank/link              bank, nickname
 *   POST /api/bank/unlink
 *   POST /api/bank/transfer          type (DEPOSIT/WITHDRAWAL), amount
 * COMMUNITY
 *   GET  /api/community/discover ?q=,  /leaderboard,  /feed,  /network
 *   GET  /api/profile       ?username=...
 *   POST /api/follow, /api/unfollow, /api/followers/remove   username
 *   POST /api/follow/respond         username, accept (true/false)
 *
 * Logged-in requests send their token in the "X-Auth-Token" header.
 * Errors come back as {"error": "..."} with a suitable HTTP status code.
 */
public class ApiHandler implements HttpHandler {

    /** Candle sizes the chart offers, in seconds. */
    private static final Set<Integer> INTERVALS = Set.of(5, 15, 60, 300);

    private final MatchingEngine engine;
    private final AuthService auth;
    private final Storage storage;
    private final CsvExporter csvExporter;
    private final PortfolioService portfolios;
    private final AlertService alerts;
    private final SocialService social;
    private final BankService bank;

    public ApiHandler(MatchingEngine engine, AuthService auth, Storage storage, CsvExporter csvExporter,
                      PortfolioService portfolios, AlertService alerts, SocialService social, BankService bank) {
        this.engine = engine;
        this.auth = auth;
        this.storage = storage;
        this.csvExporter = csvExporter;
        this.portfolios = portfolios;
        this.alerts = alerts;
        this.social = social;
        this.bank = bank;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String route = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
        try {
            Map<String, String> p = HttpUtil.readParams(ex);
            Object result = switch (route) {
                // ---------------- market
                case "GET /api/stocks" -> engine.getStocks();
                case "GET /api/orderbook" -> engine.getOrderBookSnapshot(HttpUtil.require(p, "symbol"), 12);
                case "GET /api/candles" -> candles(p);
                // ---------------- account
                case "POST /api/register" -> tokenResponse(auth.register(p.get("username"), p.get("password")));
                case "POST /api/login" -> tokenResponse(auth.login(p.get("username"), p.get("password")));
                case "POST /api/logout" -> {
                    auth.logout(token(ex, p));
                    yield ok("Logged out.");
                }
                case "GET /api/me" -> me(user(ex, p));
                case "GET /api/settings" -> social.settings(user(ex, p));
                case "POST /api/settings" -> {
                    social.updateSettings(user(ex, p), p.get("displayName"), p.get("bio"), p.get("color"),
                            p.get("visibility"), "true".equals(p.get("showAmounts")));
                    yield ok("Settings saved.");
                }
                case "POST /api/settings/password" -> {
                    auth.changePassword(user(ex, p), p.get("oldPassword"), p.get("newPassword"));
                    yield ok("Password changed.");
                }
                // ---------------- trading & portfolio
                case "GET /api/portfolio" -> portfolios.summary(user(ex, p));
                case "GET /api/portfolio/analytics" -> portfolios.analytics(user(ex, p));
                case "GET /api/portfolio/history" -> portfolios.valueHistory(user(ex, p),
                        Math.max(10, Math.min(240, intParam(p, "minutes", 180))), 120);
                case "GET /api/orders" -> engine.getOpenOrders(user(ex, p));
                case "POST /api/orders" -> placeOrder(user(ex, p), p);
                case "POST /api/orders/cancel" -> {
                    Order cancelled = engine.cancelOrder(HttpUtil.requireInt(p, "id"), user(ex, p));
                    yield Map.of("message", "Cancelled order #" + cancelled.getId(), "order", cancelled);
                }
                case "GET /api/mytrades" -> storage.findTradesForUser(user(ex, p).getId(), 200);
                case "GET /api/export" -> {
                    exportCsv(ex, user(ex, p));
                    yield null;   // the CSV has already been sent
                }
                // ---------------- watchlist
                case "GET /api/watchlist" -> storage.findWatchlist(user(ex, p).getId());
                case "POST /api/watchlist/add" -> {
                    Stock s = engine.getStock(HttpUtil.require(p, "symbol"));
                    storage.addToWatchlist(user(ex, p).getId(), s.getSymbol());
                    yield ok(s.getSymbol() + " added to your watchlist.");
                }
                case "POST /api/watchlist/remove" -> {
                    String symbol = HttpUtil.require(p, "symbol").toUpperCase();
                    storage.removeFromWatchlist(user(ex, p).getId(), symbol);
                    yield ok(symbol + " removed from your watchlist.");
                }
                // ---------------- alerts
                case "GET /api/alerts" -> alerts.list(user(ex, p));
                case "POST /api/alerts" -> alerts.create(user(ex, p), HttpUtil.require(p, "symbol"),
                        condition(p), HttpUtil.requireDouble(p, "target"));
                case "POST /api/alerts/delete" -> {
                    alerts.delete(user(ex, p), HttpUtil.requireInt(p, "id"));
                    yield ok("Alert deleted.");
                }
                // ---------------- notifications
                case "GET /api/notifications" -> notifications(user(ex, p), intParam(p, "after", 0));
                case "POST /api/notifications/read" -> {
                    storage.markNotificationsRead(user(ex, p).getId());
                    yield ok("All read.");
                }
                // ---------------- simulated bank account
                case "GET /api/bank" -> bank.overview(user(ex, p));
                case "POST /api/bank/link" -> {
                    BankAccount a = bank.link(user(ex, p), p.get("bank"), p.get("nickname"));
                    yield Map.of("message", "Linked " + a.getBankName() + " \u2022\u2022\u2022\u2022 " + a.getLastFour() + ".", "account", a);
                }
                case "POST /api/bank/unlink" -> {
                    bank.unlink(user(ex, p));
                    yield ok("Bank account unlinked.");
                }
                case "POST /api/bank/transfer" -> {
                    TransferType type;
                    try {
                        type = TransferType.valueOf(HttpUtil.require(p, "type").toUpperCase());
                    } catch (IllegalArgumentException e) {
                        throw new InvalidRequestException("Type must be DEPOSIT or WITHDRAWAL.");
                    }
                    BankTransfer t = bank.transfer(user(ex, p), type, HttpUtil.requireDouble(p, "amount"));
                    yield Map.of("message", String.format(type == TransferType.DEPOSIT
                            ? "Added \u20B9%,.2f to your trading cash." : "Moved \u20B9%,.2f to your bank.", t.amount()), "transfer", t);
                }
                // ---------------- community
                case "GET /api/community/discover" -> social.discover(user(ex, p), p.get("q"));
                case "GET /api/community/leaderboard" -> social.leaderboard(user(ex, p));
                case "GET /api/community/feed" -> social.feed(user(ex, p));
                case "GET /api/community/network" -> social.network(user(ex, p));
                case "GET /api/profile" -> social.profile(user(ex, p), HttpUtil.require(p, "username"));
                case "POST /api/follow" -> {
                    String status = social.follow(user(ex, p), HttpUtil.require(p, "username"));
                    yield Map.of("status", status, "message", status.equals("FOLLOWING")
                            ? "You are now following @" + p.get("username") + "."
                            : "Follow request sent to @" + p.get("username") + ".");
                }
                case "POST /api/unfollow" -> {
                    social.unfollow(user(ex, p), HttpUtil.require(p, "username"));
                    yield ok("Unfollowed @" + p.get("username") + ".");
                }
                case "POST /api/follow/respond" -> {
                    boolean accept = "true".equals(p.get("accept"));
                    social.respond(user(ex, p), HttpUtil.require(p, "username"), accept);
                    yield ok((accept ? "Accepted" : "Declined") + " @" + p.get("username") + ".");
                }
                case "POST /api/followers/remove" -> {
                    social.removeFollower(user(ex, p), HttpUtil.require(p, "username"));
                    yield ok("Removed @" + p.get("username") + " from your followers.");
                }
                default -> throw new NotFoundException("No such API route: " + route);
            };
            if (result != null) HttpUtil.sendJson(ex, 200, result);
        } catch (AuthException e) {
            HttpUtil.sendJson(ex, 401, Map.of("error", e.getMessage()));
        } catch (NotFoundException e) {
            HttpUtil.sendJson(ex, 404, Map.of("error", e.getMessage()));
        } catch (ExchangeException | HttpUtil.BadRequestException e) {
            HttpUtil.sendJson(ex, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            HttpUtil.sendJson(ex, 500, Map.of("error", "Server error: " + e.getMessage()));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String token(HttpExchange ex, Map<String, String> p) {
        String header = ex.getRequestHeaders().getFirst("X-Auth-Token");
        return header != null ? header : p.get("token");   // ?token= is used for the CSV download link
    }

    private HumanTrader user(HttpExchange ex, Map<String, String> p) throws AuthException {
        return auth.authenticate(token(ex, p));
    }

    private static Map<String, Object> ok(String message) {
        return Map.of("ok", true, "message", message);
    }

    private static int intParam(Map<String, String> p, String name, int fallback) {
        try {
            return Integer.parseInt(p.getOrDefault(name, String.valueOf(fallback)).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Map<String, Object> tokenResponse(String token) throws AuthException {
        HumanTrader t = auth.authenticate(token);
        return Map.of("token", token, "username", t.getUsername());
    }

    private Map<String, Object> me(HumanTrader t) {
        UserProfile profile = storage.findProfile(t.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", t.getUsername());
        m.put("displayName", profile.shownName());
        m.put("color", profile.avatarColor());
        m.put("visibility", profile.visibility());
        return m;
    }

    /** Builds an Order object from the form fields. This is where the subclass is chosen. */
    private OrderResult placeOrder(HumanTrader trader, Map<String, String> p)
            throws ExchangeException, HttpUtil.BadRequestException {
        String symbol = HttpUtil.require(p, "symbol");
        Side side;
        try {
            side = Side.valueOf(HttpUtil.require(p, "side").toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidOrderException("Side must be BUY or SELL.");
        }
        int quantity = HttpUtil.requireInt(p, "quantity");
        String type = p.getOrDefault("type", "LIMIT").toUpperCase();

        Order order = switch (type) {
            case "LIMIT" -> new LimitOrder(trader, symbol, side, quantity, HttpUtil.requireDouble(p, "price"));
            case "MARKET" -> new MarketOrder(trader, symbol, side, quantity);
            default -> throw new InvalidOrderException("Order type must be LIMIT or MARKET.");
        };
        return engine.placeOrder(order);   // may throw InsufficientFunds / InsufficientShares / InvalidOrder
    }

    private static AlertCondition condition(Map<String, String> p) throws HttpUtil.BadRequestException,
            InvalidRequestException {
        try {
            return AlertCondition.valueOf(HttpUtil.require(p, "condition").toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Condition must be ABOVE or BELOW.");
        }
    }

    private Map<String, Object> candles(Map<String, String> p) throws ExchangeException, HttpUtil.BadRequestException {
        int interval = intParam(p, "interval", 15);
        if (!INTERVALS.contains(interval)) {
            throw new InvalidRequestException("Interval must be one of " + INTERVALS + " seconds.");
        }
        int limit = Math.max(10, Math.min(1000, intParam(p, "limit", 400)));
        synchronized (engine) {   // a bot trade must not add a candle while we copy the list
            Stock s = engine.getStock(HttpUtil.require(p, "symbol"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("symbol", s.getSymbol());
            m.put("interval", interval);
            m.put("candles", s.getCandles(interval, limit));
            return m;
        }
    }

    private Map<String, Object> notifications(HumanTrader t, int after) {
        List<Notification> list = storage.findNotifications(t.getId(), after, 40);
        int unread = 0;
        for (Notification n : storage.findNotifications(t.getId(), 0, 100)) if (!n.read()) unread++;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", list);
        m.put("unread", unread);
        return m;
    }

    private void exportCsv(HttpExchange ex, HumanTrader t) throws IOException {
        Path file = csvExporter.export(t.getUsername(), storage.findTradesForUser(t.getId(), 10_000));
        ex.getResponseHeaders().set("Content-Disposition",
                "attachment; filename=\"" + file.getFileName() + "\"");
        HttpUtil.send(ex, 200, "text/csv; charset=utf-8", Files.readAllBytes(file));
    }
}
