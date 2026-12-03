package com.minix.data;

import com.minix.exceptions.AuthException;
import com.minix.exceptions.DataAccessException;
import com.minix.model.AlertCondition;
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DATABASE CONNECTIVITY (JDBC): stores users, holdings and trades in an SQLite file.
 *
 * Key JDBC ideas used here:
 *   - DriverManager.getConnection("jdbc:sqlite:...")  opens the database
 *   - PreparedStatement with ? placeholders            safe from SQL injection
 *   - ResultSet                                        reading rows of a SELECT
 *   - try-with-resources                               statements are always closed
 *   - transactions (setAutoCommit(false) / commit)     all-or-nothing updates
 *   - migrations (ALTER TABLE ... ADD COLUMN)          old database files keep working
 *
 * One connection is shared, and every method is synchronized, because SQLite allows only
 * one writer at a time and several threads (website + bots) may call us.
 */
public class SqliteStorage implements Storage {

    private final Path dbFile;
    private Connection connection;

    public SqliteStorage(Path dbFile) {
        this.dbFile = dbFile;
    }

    /** True if the SQLite JDBC driver jar is on the classpath. */
    public static boolean isDriverAvailable() {
        try {
            Class.forName("org.sqlite.JDBC");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;   // jar missing, or one of the jars it needs is missing
        }
    }

    @Override
    public synchronized void init() {
        try {
            if (dbFile.getParent() != null) Files.createDirectories(dbFile.getParent());
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS users (
                            id            INTEGER PRIMARY KEY AUTOINCREMENT,
                            username      TEXT    NOT NULL UNIQUE,
                            password_hash TEXT    NOT NULL,
                            cash          REAL    NOT NULL,
                            created_at    TEXT    DEFAULT CURRENT_TIMESTAMP
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS holdings (
                            user_id   INTEGER NOT NULL REFERENCES users(id),
                            symbol    TEXT    NOT NULL,
                            quantity  INTEGER NOT NULL,
                            avg_price REAL    NOT NULL,
                            PRIMARY KEY (user_id, symbol)
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS trades (
                            id        INTEGER PRIMARY KEY AUTOINCREMENT,
                            symbol    TEXT    NOT NULL,
                            price     REAL    NOT NULL,
                            quantity  INTEGER NOT NULL,
                            buyer     TEXT    NOT NULL,
                            seller    TEXT    NOT NULL,
                            buyer_id  INTEGER,
                            seller_id INTEGER,
                            time      INTEGER NOT NULL
                        )""");
                st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_trades_buyer ON trades(buyer_id)");
                st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_trades_seller ON trades(seller_id)");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS watchlist (
                            user_id  INTEGER NOT NULL REFERENCES users(id),
                            symbol   TEXT    NOT NULL,
                            added_at INTEGER NOT NULL,
                            PRIMARY KEY (user_id, symbol)
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS alerts (
                            id              INTEGER PRIMARY KEY AUTOINCREMENT,
                            user_id         INTEGER NOT NULL REFERENCES users(id),
                            symbol          TEXT    NOT NULL,
                            condition       TEXT    NOT NULL,
                            target          REAL    NOT NULL,
                            created_at      INTEGER NOT NULL,
                            triggered_at    INTEGER NOT NULL DEFAULT 0,
                            triggered_price REAL    NOT NULL DEFAULT 0
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS notifications (
                            id      INTEGER PRIMARY KEY AUTOINCREMENT,
                            user_id INTEGER NOT NULL REFERENCES users(id),
                            type    TEXT    NOT NULL,
                            message TEXT    NOT NULL,
                            time    INTEGER NOT NULL,
                            is_read INTEGER NOT NULL DEFAULT 0
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS follows (
                            follower_id INTEGER NOT NULL REFERENCES users(id),
                            followee_id INTEGER NOT NULL REFERENCES users(id),
                            status      TEXT    NOT NULL,
                            time        INTEGER NOT NULL,
                            PRIMARY KEY (follower_id, followee_id)
                        )""");
            }
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS bank_accounts (
                            user_id   INTEGER PRIMARY KEY REFERENCES users(id),
                            bank_name TEXT    NOT NULL,
                            nickname  TEXT,
                            last_four TEXT    NOT NULL,
                            balance   REAL    NOT NULL,
                            linked_at INTEGER NOT NULL
                        )""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS bank_transfers (
                            id        INTEGER PRIMARY KEY AUTOINCREMENT,
                            user_id   INTEGER NOT NULL REFERENCES users(id),
                            type      TEXT    NOT NULL,
                            amount    REAL    NOT NULL,
                            bank_name TEXT    NOT NULL,
                            time      INTEGER NOT NULL
                        )""");
            }
            // MIGRATION: databases created by the first version have no profile columns yet
            addColumnIfMissing("users", "display_name", "TEXT");
            addColumnIfMissing("users", "bio", "TEXT");
            addColumnIfMissing("users", "avatar_color", "TEXT");
            addColumnIfMissing("users", "visibility", "TEXT NOT NULL DEFAULT 'PUBLIC'");
            addColumnIfMissing("users", "show_amounts", "INTEGER NOT NULL DEFAULT 1");
            addColumnIfMissing("users", "joined_at", "INTEGER NOT NULL DEFAULT 0");
        } catch (Exception e) {
            throw new DataAccessException("Could not open database " + dbFile, e);
        }
    }

    /** PRAGMA table_info lists a table's columns; add the column only if it is not there yet. */
    private void addColumnIfMissing(String table, String column, String definition) throws SQLException {
        Set<String> columns = new HashSet<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) columns.add(rs.getString("name"));
        }
        if (!columns.contains(column)) {
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
            }
        }
    }

    @Override
    public synchronized UserRecord createUser(String username, String passwordHash, double startingCash)
            throws AuthException {
        if (findUser(username) != null) {
            throw new AuthException("Username '" + username + "' is already taken.");
        }
        String sql = "INSERT INTO users (username, password_hash, cash, joined_at) VALUES (?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setDouble(3, startingCash);
            ps.setLong(4, System.currentTimeMillis());
            ps.executeUpdate();
            return new UserRecord(lastInsertId(), username, passwordHash, startingCash, List.of());
        } catch (SQLException e) {
            throw new DataAccessException("Could not create user", e);
        }
    }

    @Override
    public synchronized UserRecord findUser(String username) {
        String sql = "SELECT id, username, password_hash, cash FROM users WHERE username = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long id = rs.getLong("id");
                return new UserRecord(id, rs.getString("username"), rs.getString("password_hash"),
                        rs.getDouble("cash"), loadHoldings(id));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read user", e);
        }
    }

    @Override
    public synchronized List<UserRecord> listUsers() {
        List<UserRecord> users = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, username, password_hash, cash FROM users ORDER BY id")) {
            while (rs.next()) {
                users.add(new UserRecord(rs.getLong("id"), rs.getString("username"),
                        rs.getString("password_hash"), rs.getDouble("cash"), List.of()));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not list users", e);
        }
        // holdings are read in a second pass, so the first ResultSet is already closed
        List<UserRecord> full = new ArrayList<>();
        try {
            for (UserRecord u : users) {
                full.add(new UserRecord(u.id(), u.username(), u.passwordHash(), u.cash(), loadHoldings(u.id())));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not list users", e);
        }
        return full;
    }

    private List<HoldingRecord> loadHoldings(long userId) throws SQLException {
        List<HoldingRecord> list = new ArrayList<>();
        String sql = "SELECT symbol, quantity, avg_price FROM holdings WHERE user_id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new HoldingRecord(rs.getString(1), rs.getInt(2), rs.getDouble(3)));
                }
            }
        }
        return list;
    }

    /**
     * Saves cash and replaces all holdings of the user inside ONE TRANSACTION:
     * either every statement succeeds, or none of them is applied (rollback).
     */
    @Override
    public synchronized void saveTraderState(Trader trader) {
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement cash = connection.prepareStatement("UPDATE users SET cash = ? WHERE id = ?");
                 PreparedStatement del = connection.prepareStatement("DELETE FROM holdings WHERE user_id = ?");
                 PreparedStatement ins = connection.prepareStatement(
                         "INSERT INTO holdings (user_id, symbol, quantity, avg_price) VALUES (?, ?, ?, ?)")) {
                cash.setDouble(1, trader.getCash());
                cash.setLong(2, trader.getId());
                cash.executeUpdate();

                del.setLong(1, trader.getId());
                del.executeUpdate();

                for (Map.Entry<String, Integer> h : trader.getHoldings().entrySet()) {
                    ins.setLong(1, trader.getId());
                    ins.setString(2, h.getKey());
                    ins.setInt(3, h.getValue());
                    ins.setDouble(4, trader.getAveragePrice(h.getKey()));
                    ins.addBatch();
                }
                ins.executeBatch();
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not save trader " + trader.getUsername(), e);
        }
    }

    @Override
    public synchronized void saveTrade(Trade t) {
        String sql = "INSERT INTO trades (symbol, price, quantity, buyer, seller, buyer_id, seller_id, time) "
                   + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, t.getSymbol());
            ps.setDouble(2, t.getPrice());
            ps.setInt(3, t.getQuantity());
            ps.setString(4, t.getBuyer().getUsername());
            ps.setString(5, t.getSeller().getUsername());
            setIdOrNull(ps, 6, t.getBuyer());
            setIdOrNull(ps, 7, t.getSeller());
            ps.setLong(8, t.getTime());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Could not save trade", e);
        }
    }

    /** Bots are not stored in the users table, so their id column is left empty (NULL). */
    private static void setIdOrNull(PreparedStatement ps, int index, Trader trader) throws SQLException {
        if (trader.isBot()) ps.setNull(index, java.sql.Types.INTEGER);
        else ps.setLong(index, trader.getId());
    }

    @Override
    public synchronized List<TradeRecord> findTradesForUser(long userId, int limit) {
        String sql = "SELECT time, symbol, price, quantity, buyer, seller, buyer_id FROM trades "
                   + "WHERE buyer_id = ? OR seller_id = ? ORDER BY time DESC, id DESC LIMIT ?";
        List<TradeRecord> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, userId);
            ps.setInt(3, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean iBought = rs.getLong("buyer_id") == userId && !rs.wasNull();
                    list.add(new TradeRecord(
                            rs.getLong("time"),
                            rs.getString("symbol"),
                            iBought ? "BUY" : "SELL",
                            rs.getInt("quantity"),
                            rs.getDouble("price"),
                            iBought ? rs.getString("seller") : rs.getString("buyer")));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read trades", e);
        }
        return list;
    }

    @Override
    public synchronized void updatePassword(long userId, String passwordHash) {
        update("UPDATE users SET password_hash = ? WHERE id = ?", passwordHash, userId);
    }

    // ================================================================ profile

    @Override
    public synchronized UserProfile findProfile(long userId) {
        String sql = "SELECT id, username, display_name, bio, avatar_color, visibility, show_amounts, joined_at "
                   + "FROM users WHERE id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String color = rs.getString("avatar_color");
                return new UserProfile(rs.getLong("id"), rs.getString("username"), rs.getString("display_name"),
                        rs.getString("bio"), color == null ? UserProfile.DEFAULT_COLOR : color,
                        Visibility.parse(rs.getString("visibility")), rs.getInt("show_amounts") == 1,
                        rs.getLong("joined_at"));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read profile", e);
        }
    }

    @Override
    public synchronized void updateProfile(long userId, String displayName, String bio, String avatarColor,
                                           Visibility visibility, boolean showAmounts) {
        update("UPDATE users SET display_name = ?, bio = ?, avatar_color = ?, visibility = ?, show_amounts = ? "
                + "WHERE id = ?", displayName, bio, avatarColor, visibility.name(), showAmounts ? 1 : 0, userId);
    }

    // ================================================================ watchlist

    @Override
    public synchronized List<String> findWatchlist(long userId) {
        List<String> symbols = new ArrayList<>();
        String sql = "SELECT symbol FROM watchlist WHERE user_id = ? ORDER BY added_at";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) symbols.add(rs.getString(1));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read watchlist", e);
        }
        return symbols;
    }

    @Override
    public synchronized void addToWatchlist(long userId, String symbol) {
        // INSERT OR IGNORE: starring a stock twice is harmless
        update("INSERT OR IGNORE INTO watchlist (user_id, symbol, added_at) VALUES (?, ?, ?)",
                userId, symbol, System.currentTimeMillis());
    }

    @Override
    public synchronized void removeFromWatchlist(long userId, String symbol) {
        update("DELETE FROM watchlist WHERE user_id = ? AND symbol = ?", userId, symbol);
    }

    // ================================================================ alerts

    @Override
    public synchronized PriceAlert createAlert(PriceAlert a) {
        String sql = "INSERT INTO alerts (user_id, symbol, condition, target, created_at) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, a.getUserId());
            ps.setString(2, a.getSymbol());
            ps.setString(3, a.getCondition().name());
            ps.setDouble(4, a.getTarget());
            ps.setLong(5, a.getCreatedAt());
            ps.executeUpdate();
            return a.withId(lastInsertId());
        } catch (SQLException e) {
            throw new DataAccessException("Could not save alert", e);
        }
    }

    @Override
    public synchronized List<PriceAlert> findAlerts(long userId) {
        return queryAlerts("SELECT * FROM alerts WHERE user_id = ? ORDER BY id DESC", userId);
    }

    @Override
    public synchronized List<PriceAlert> findActiveAlerts() {
        return queryAlerts("SELECT * FROM alerts WHERE triggered_at = 0 ORDER BY id");
    }

    private List<PriceAlert> queryAlerts(String sql, Object... args) {
        List<PriceAlert> list = new ArrayList<>();
        try (PreparedStatement ps = prepare(sql, args); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new PriceAlert(rs.getLong("id"), rs.getLong("user_id"), rs.getString("symbol"),
                        AlertCondition.valueOf(rs.getString("condition")), rs.getDouble("target"),
                        rs.getLong("created_at"), rs.getLong("triggered_at"), rs.getDouble("triggered_price")));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read alerts", e);
        }
        return list;
    }

    @Override
    public synchronized void markAlertTriggered(PriceAlert a) {
        update("UPDATE alerts SET triggered_at = ?, triggered_price = ? WHERE id = ?",
                a.getTriggeredAt(), a.getTriggeredPrice(), a.getId());
    }

    @Override
    public synchronized void deleteAlert(long alertId, long userId) {
        update("DELETE FROM alerts WHERE id = ? AND user_id = ?", alertId, userId);
    }

    // ================================================================ notifications

    @Override
    public synchronized void addNotification(long userId, String type, String message) {
        update("INSERT INTO notifications (user_id, type, message, time) VALUES (?, ?, ?, ?)",
                userId, type, message, System.currentTimeMillis());
    }

    @Override
    public synchronized List<Notification> findNotifications(long userId, long afterId, int limit) {
        List<Notification> list = new ArrayList<>();
        String sql = "SELECT * FROM notifications WHERE user_id = ? AND id > ? ORDER BY id DESC LIMIT ?";
        try (PreparedStatement ps = prepare(sql, userId, afterId, limit); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Notification(rs.getLong("id"), rs.getLong("user_id"), rs.getString("type"),
                        rs.getString("message"), rs.getLong("time"), rs.getInt("is_read") == 1));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read notifications", e);
        }
        return list;
    }

    @Override
    public synchronized void markNotificationsRead(long userId) {
        update("UPDATE notifications SET is_read = 1 WHERE user_id = ?", userId);
    }

    // ================================================================ follows

    @Override
    public synchronized FollowStatus findFollow(long followerId, long followeeId) {
        String sql = "SELECT status FROM follows WHERE follower_id = ? AND followee_id = ?";
        try (PreparedStatement ps = prepare(sql, followerId, followeeId); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? FollowStatus.valueOf(rs.getString(1)) : null;
        } catch (SQLException e) {
            throw new DataAccessException("Could not read follow", e);
        }
    }

    @Override
    public synchronized void saveFollow(long followerId, long followeeId, FollowStatus status) {
        // UPSERT: insert a new row, or update the status if the pair already exists
        update("INSERT INTO follows (follower_id, followee_id, status, time) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT(follower_id, followee_id) DO UPDATE SET status = excluded.status, time = excluded.time",
                followerId, followeeId, status.name(), System.currentTimeMillis());
    }

    @Override
    public synchronized void deleteFollow(long followerId, long followeeId) {
        update("DELETE FROM follows WHERE follower_id = ? AND followee_id = ?", followerId, followeeId);
    }

    @Override
    public synchronized List<FollowRecord> findFollowers(long userId) {
        return queryFollows("WHERE f.followee_id = ?", userId);
    }

    @Override
    public synchronized List<FollowRecord> findFollowing(long userId) {
        return queryFollows("WHERE f.follower_id = ?", userId);
    }

    /** A JOIN with the users table twice, to get both usernames in one query. */
    private List<FollowRecord> queryFollows(String where, long userId) {
        String sql = "SELECT f.follower_id, a.username AS follower, f.followee_id, b.username AS followee, "
                   + "f.status, f.time FROM follows f "
                   + "JOIN users a ON a.id = f.follower_id JOIN users b ON b.id = f.followee_id "
                   + where + " ORDER BY f.time DESC";
        List<FollowRecord> list = new ArrayList<>();
        try (PreparedStatement ps = prepare(sql, userId); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new FollowRecord(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                        FollowStatus.valueOf(rs.getString(5)), rs.getLong(6)));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read follows", e);
        }
        return list;
    }

    // ================================================================ simulated bank account

    @Override
    public synchronized BankAccount findBankAccount(long userId) {
        try (PreparedStatement ps = prepare("SELECT * FROM bank_accounts WHERE user_id = ?", userId);
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) return null;
            return new BankAccount(rs.getLong("user_id"), rs.getString("bank_name"), rs.getString("nickname"),
                    rs.getString("last_four"), rs.getDouble("balance"), rs.getLong("linked_at"));
        } catch (SQLException e) {
            throw new DataAccessException("Could not read bank account", e);
        }
    }

    @Override
    public synchronized void saveBankAccount(BankAccount a) {
        update("INSERT INTO bank_accounts (user_id, bank_name, nickname, last_four, balance, linked_at) "
                + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(user_id) DO UPDATE SET bank_name = excluded.bank_name, "
                + "nickname = excluded.nickname, last_four = excluded.last_four, balance = excluded.balance, "
                + "linked_at = excluded.linked_at",
                a.getUserId(), a.getBankName(), a.getNickname(), a.getLastFour(), a.getBalance(), a.getLinkedAt());
    }

    @Override
    public synchronized void deleteBankAccount(long userId) {
        update("DELETE FROM bank_accounts WHERE user_id = ?", userId);
    }

    /** TRANSACTION: three changes that must all happen, or none (e.g. if the program crashes halfway). */
    @Override
    public synchronized BankTransfer saveTransfer(Trader trader, BankAccount account, BankTransfer t) {
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement cash = prepare("UPDATE users SET cash = ? WHERE id = ?", trader.getCash(), trader.getId());
                 PreparedStatement bank = prepare("UPDATE bank_accounts SET balance = ? WHERE user_id = ?",
                         account.getBalance(), account.getUserId());
                 PreparedStatement ins = prepare("INSERT INTO bank_transfers (user_id, type, amount, bank_name, time) "
                         + "VALUES (?, ?, ?, ?, ?)", t.userId(), t.type().name(), t.amount(), t.bankName(), t.time())) {
                cash.executeUpdate();
                bank.executeUpdate();
                ins.executeUpdate();
                long id = lastInsertId();
                connection.commit();
                return new BankTransfer(id, t.userId(), t.type(), t.amount(), t.bankName(), t.time());
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not save transfer", e);
        }
    }

    @Override
    public synchronized List<BankTransfer> findTransfers(long userId, int limit) {
        List<BankTransfer> list = new ArrayList<>();
        try (PreparedStatement ps = prepare("SELECT * FROM bank_transfers WHERE user_id = ? ORDER BY time DESC, id DESC LIMIT ?",
                userId, limit); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new BankTransfer(rs.getLong("id"), rs.getLong("user_id"), TransferType.valueOf(rs.getString("type")),
                        rs.getDouble("amount"), rs.getString("bank_name"), rs.getLong("time")));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Could not read transfers", e);
        }
        return list;
    }

    /** SQL does the adding up: CASE turns each withdrawal into a negative number, SUM adds them all. */
    @Override
    public synchronized double netDeposits(long userId) {
        String sql = "SELECT COALESCE(SUM(CASE WHEN type = 'DEPOSIT' THEN amount ELSE -amount END), 0) "
                   + "FROM bank_transfers WHERE user_id = ?";
        try (PreparedStatement ps = prepare(sql, userId); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getDouble(1);
        } catch (SQLException e) {
            throw new DataAccessException("Could not add up transfers", e);
        }
    }

    // ================================================================ small JDBC helpers

    /**
     * The id SQLite gave the row we just inserted. Safe because every method is synchronized,
     * so no other insert can happen on this connection in between.
     */
    private long lastInsertId() throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT last_insert_rowid()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /** Creates a PreparedStatement and fills each ? with the matching argument. */
    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        PreparedStatement ps = connection.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
        return ps;
    }

    /** Runs an INSERT / UPDATE / DELETE. */
    private void update(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args)) {
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Database update failed", e);
        }
    }

    @Override
    public String describe() {
        return "SQLite database (" + dbFile + ")";
    }
}
