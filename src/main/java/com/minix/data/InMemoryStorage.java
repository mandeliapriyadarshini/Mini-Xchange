package com.minix.data;

import com.minix.exceptions.AuthException;
import com.minix.model.BankAccount;
import com.minix.model.BankTransfer;
import com.minix.model.FollowStatus;
import com.minix.model.Notification;
import com.minix.model.PriceAlert;
import com.minix.model.Trade;
import com.minix.model.Trader;
import com.minix.model.TransferType;
import com.minix.model.UserProfile;
import com.minix.model.Visibility;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A second implementation of Storage that keeps everything in memory (lost on restart).
 * Used by tests and as a fallback when the SQLite driver is not available, so the
 * exchange still runs. This shows POLYMORPHISM: Main can use either class as a "Storage".
 */
public class InMemoryStorage implements Storage {

    private final Map<String, UserRecord> users = new LinkedHashMap<>();   // username -> user
    private final Map<Long, String> usernames = new HashMap<>();           // id -> username
    private final Map<Long, UserProfile> profiles = new HashMap<>();
    private final List<Trade> trades = new ArrayList<>();
    private final Map<Long, Set<String>> watchlists = new HashMap<>();     // LinkedHashSet keeps order
    private final Map<Long, PriceAlert> alerts = new LinkedHashMap<>();
    private final List<Notification> notifications = new ArrayList<>();
    private final Map<String, FollowRecord> follows = new LinkedHashMap<>();   // "a->b" -> follow
    private final Map<Long, BankAccount> banks = new HashMap<>();
    private final List<BankTransfer> transfers = new ArrayList<>();
    private long nextId = 1;

    @Override
    public void init() {
        // nothing to prepare
    }

    // ------------------------------------------------------------ users & trading

    @Override
    public synchronized UserRecord createUser(String username, String passwordHash, double startingCash)
            throws AuthException {
        if (users.containsKey(username)) {
            throw new AuthException("Username '" + username + "' is already taken.");
        }
        UserRecord u = new UserRecord(nextId++, username, passwordHash, startingCash, List.of());
        users.put(username, u);
        usernames.put(u.id(), username);
        profiles.put(u.id(), new UserProfile(u.id(), username, null, null, UserProfile.DEFAULT_COLOR,
                Visibility.PUBLIC, true, System.currentTimeMillis()));
        return u;
    }

    @Override
    public synchronized UserRecord findUser(String username) {
        return users.get(username);
    }

    @Override
    public synchronized List<UserRecord> listUsers() {
        return new ArrayList<>(users.values());
    }

    @Override
    public synchronized void saveTraderState(Trader trader) {
        UserRecord old = users.get(trader.getUsername());
        if (old == null) return;
        List<HoldingRecord> holdings = new ArrayList<>();
        for (Map.Entry<String, Integer> h : trader.getHoldings().entrySet()) {
            holdings.add(new HoldingRecord(h.getKey(), h.getValue(), trader.getAveragePrice(h.getKey())));
        }
        users.put(trader.getUsername(),
                new UserRecord(old.id(), old.username(), old.passwordHash(), trader.getCash(), holdings));
    }

    @Override
    public synchronized void saveTrade(Trade trade) {
        trades.add(trade);
    }

    @Override
    public synchronized List<TradeRecord> findTradesForUser(long userId, int limit) {
        List<TradeRecord> list = new ArrayList<>();
        for (int i = trades.size() - 1; i >= 0 && list.size() < limit; i--) {
            Trade t = trades.get(i);
            boolean bought = !t.getBuyer().isBot() && t.getBuyer().getId() == userId;
            boolean sold = !t.getSeller().isBot() && t.getSeller().getId() == userId;
            if (bought || sold) {
                list.add(new TradeRecord(t.getTime(), t.getSymbol(), bought ? "BUY" : "SELL",
                        t.getQuantity(), t.getPrice(),
                        bought ? t.getSeller().getUsername() : t.getBuyer().getUsername()));
            }
        }
        // trades may have been added out of time order (seeded history), so sort newest first
        list.sort((a, b) -> Long.compare(b.time(), a.time()));
        return list;
    }

    @Override
    public synchronized void updatePassword(long userId, String passwordHash) {
        UserRecord old = users.get(usernames.get(userId));
        if (old != null) {
            users.put(old.username(), new UserRecord(old.id(), old.username(), passwordHash, old.cash(), old.holdings()));
        }
    }

    // ------------------------------------------------------------ profile

    @Override
    public synchronized UserProfile findProfile(long userId) {
        return profiles.get(userId);
    }

    @Override
    public synchronized void updateProfile(long userId, String displayName, String bio, String avatarColor,
                                           Visibility visibility, boolean showAmounts) {
        UserProfile old = profiles.get(userId);
        if (old != null) {
            profiles.put(userId, new UserProfile(userId, old.username(), displayName, bio, avatarColor,
                    visibility, showAmounts, old.createdAt()));
        }
    }

    // ------------------------------------------------------------ watchlist

    @Override
    public synchronized List<String> findWatchlist(long userId) {
        return new ArrayList<>(watchlists.getOrDefault(userId, Set.of()));
    }

    @Override
    public synchronized void addToWatchlist(long userId, String symbol) {
        watchlists.computeIfAbsent(userId, id -> new LinkedHashSet<>()).add(symbol);
    }

    @Override
    public synchronized void removeFromWatchlist(long userId, String symbol) {
        Set<String> list = watchlists.get(userId);
        if (list != null) list.remove(symbol);
    }

    // ------------------------------------------------------------ alerts

    @Override
    public synchronized PriceAlert createAlert(PriceAlert alert) {
        PriceAlert saved = alert.withId(nextId++);
        alerts.put(saved.getId(), saved);
        return saved;
    }

    @Override
    public synchronized List<PriceAlert> findAlerts(long userId) {
        List<PriceAlert> list = new ArrayList<>();
        for (PriceAlert a : alerts.values()) {
            if (a.getUserId() == userId) list.add(0, a);   // add at the front: newest first
        }
        return list;
    }

    @Override
    public synchronized List<PriceAlert> findActiveAlerts() {
        List<PriceAlert> list = new ArrayList<>();
        for (PriceAlert a : alerts.values()) {
            if (!a.isTriggered()) list.add(a);
        }
        return list;
    }

    @Override
    public synchronized void markAlertTriggered(PriceAlert alert) {
        alerts.put(alert.getId(), alert);   // the object already holds the triggered time and price
    }

    @Override
    public synchronized void deleteAlert(long alertId, long userId) {
        PriceAlert a = alerts.get(alertId);
        if (a != null && a.getUserId() == userId) alerts.remove(alertId);
    }

    // ------------------------------------------------------------ notifications

    @Override
    public synchronized void addNotification(long userId, String type, String message) {
        notifications.add(new Notification(nextId++, userId, type, message, System.currentTimeMillis(), false));
    }

    @Override
    public synchronized List<Notification> findNotifications(long userId, long afterId, int limit) {
        List<Notification> list = new ArrayList<>();
        for (int i = notifications.size() - 1; i >= 0 && list.size() < limit; i--) {
            Notification n = notifications.get(i);
            if (n.userId() == userId && n.id() > afterId) list.add(n);
        }
        return list;
    }

    @Override
    public synchronized void markNotificationsRead(long userId) {
        for (int i = 0; i < notifications.size(); i++) {
            Notification n = notifications.get(i);
            if (n.userId() == userId && !n.read()) {
                // records are immutable, so replace the old one with a "read" copy
                notifications.set(i, new Notification(n.id(), n.userId(), n.type(), n.message(), n.time(), true));
            }
        }
    }

    // ------------------------------------------------------------ follows

    private static String key(long followerId, long followeeId) {
        return followerId + "->" + followeeId;
    }

    @Override
    public synchronized FollowStatus findFollow(long followerId, long followeeId) {
        FollowRecord f = follows.get(key(followerId, followeeId));
        return f == null ? null : f.status();
    }

    @Override
    public synchronized void saveFollow(long followerId, long followeeId, FollowStatus status) {
        follows.put(key(followerId, followeeId), new FollowRecord(followerId, usernames.get(followerId),
                followeeId, usernames.get(followeeId), status, System.currentTimeMillis()));
    }

    @Override
    public synchronized void deleteFollow(long followerId, long followeeId) {
        follows.remove(key(followerId, followeeId));
    }

    @Override
    public synchronized List<FollowRecord> findFollowers(long userId) {
        List<FollowRecord> list = new ArrayList<>();
        for (FollowRecord f : follows.values()) {
            if (f.followeeId() == userId) list.add(0, f);
        }
        return list;
    }

    @Override
    public synchronized List<FollowRecord> findFollowing(long userId) {
        List<FollowRecord> list = new ArrayList<>();
        for (FollowRecord f : follows.values()) {
            if (f.followerId() == userId) list.add(0, f);
        }
        return list;
    }

    // ------------------------------------------------------------ simulated bank account

    @Override
    public synchronized BankAccount findBankAccount(long userId) {
        return banks.get(userId);
    }

    @Override
    public synchronized void saveBankAccount(BankAccount account) {
        banks.put(account.getUserId(), account);
    }

    @Override
    public synchronized void deleteBankAccount(long userId) {
        banks.remove(userId);
    }

    @Override
    public synchronized BankTransfer saveTransfer(Trader trader, BankAccount account, BankTransfer t) {
        saveTraderState(trader);
        banks.put(account.getUserId(), account);
        BankTransfer saved = new BankTransfer(nextId++, t.userId(), t.type(), t.amount(), t.bankName(), t.time());
        transfers.add(saved);
        return saved;
    }

    @Override
    public synchronized List<BankTransfer> findTransfers(long userId, int limit) {
        List<BankTransfer> list = new ArrayList<>();
        for (int i = transfers.size() - 1; i >= 0 && list.size() < limit; i--) {
            if (transfers.get(i).userId() == userId) list.add(transfers.get(i));
        }
        return list;
    }

    @Override
    public synchronized double netDeposits(long userId) {
        double total = 0;
        for (BankTransfer t : transfers) {
            if (t.userId() == userId) total += t.type() == TransferType.DEPOSIT ? t.amount() : -t.amount();
        }
        return total;
    }

    @Override
    public String describe() {
        return "in-memory storage (data is NOT saved when the server stops)";
    }
}
