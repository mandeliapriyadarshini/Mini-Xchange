package com.minix.data;

import com.minix.exceptions.AuthException;
import com.minix.model.BankAccount;
import com.minix.model.BankTransfer;
import com.minix.model.FollowStatus;
import com.minix.model.Notification;
import com.minix.model.PriceAlert;
import com.minix.model.Trade;
import com.minix.model.Trader;
import com.minix.model.UserProfile;
import com.minix.model.Visibility;

import java.util.List;

/**
 * INTERFACE: everything the app needs from permanent storage, without saying HOW it is stored.
 *
 * Two classes implement it:
 *   - SqliteStorage   : the real one, uses JDBC and an SQLite database file
 *   - InMemoryStorage : keeps data in HashMaps (used by tests, and as a fallback if the
 *                       SQLite driver is missing)
 * The rest of the program only ever uses the type "Storage", so we can swap one for the
 * other in a single line in Main. That is programming to an interface.
 */
public interface Storage {

    /** Create tables etc. Called once at startup. */
    void init();

    // ------------------------------------------------------------ users & trading

    /** @throws AuthException if the username is already taken */
    UserRecord createUser(String username, String passwordHash, double startingCash) throws AuthException;

    /** @return the user, or null if there is no such username */
    UserRecord findUser(String username);

    /** Every registered user (for Discover and the leaderboard). */
    List<UserRecord> listUsers();

    /** Save a human trader's current cash and holdings. */
    void saveTraderState(Trader trader);

    /** Save a trade that involved at least one human. */
    void saveTrade(Trade trade);

    /** Most recent trades of a user, newest first. */
    List<TradeRecord> findTradesForUser(long userId, int limit);

    void updatePassword(long userId, String passwordHash);

    // ------------------------------------------------------------ profile & privacy

    /** @return the profile, or null if there is no such user */
    UserProfile findProfile(long userId);

    void updateProfile(long userId, String displayName, String bio, String avatarColor,
                       Visibility visibility, boolean showAmounts);

    // ------------------------------------------------------------ watchlist

    /** Symbols the user starred, in the order they were added. */
    List<String> findWatchlist(long userId);

    void addToWatchlist(long userId, String symbol);

    void removeFromWatchlist(long userId, String symbol);

    // ------------------------------------------------------------ price alerts

    /** Saves a new alert and returns it with its database id. */
    PriceAlert createAlert(PriceAlert alert);

    /** All alerts of one user, newest first. */
    List<PriceAlert> findAlerts(long userId);

    /** Alerts that have not fired yet, for every user (loaded once at startup). */
    List<PriceAlert> findActiveAlerts();

    void markAlertTriggered(PriceAlert alert);

    /** Deletes an alert, but only if it belongs to that user. */
    void deleteAlert(long alertId, long userId);

    // ------------------------------------------------------------ notifications

    void addNotification(long userId, String type, String message);

    /** Newest first. Only notifications with an id greater than afterId. */
    List<Notification> findNotifications(long userId, long afterId, int limit);

    void markNotificationsRead(long userId);

    // ------------------------------------------------------------ follows

    /** @return the status, or null if follower does not follow (or request) followee */
    FollowStatus findFollow(long followerId, long followeeId);

    /** Creates the follow, or updates its status if it already exists. */
    void saveFollow(long followerId, long followeeId, FollowStatus status);

    void deleteFollow(long followerId, long followeeId);

    /** Everyone who follows (or asked to follow) this user. */
    List<FollowRecord> findFollowers(long userId);

    /** Everyone this user follows (or asked to follow). */
    List<FollowRecord> findFollowing(long userId);

    // ------------------------------------------------------------ simulated bank account

    /** @return the user's pretend bank account, or null if none is linked */
    BankAccount findBankAccount(long userId);

    /** Links a pretend bank account (one per user). */
    void saveBankAccount(BankAccount account);

    void deleteBankAccount(long userId);

    /**
     * Saves a transfer: the trader's new cash, the bank's new balance and the transfer itself,
     * ALL OR NOTHING (one database transaction). @return the transfer with its database id
     */
    BankTransfer saveTransfer(Trader trader, BankAccount account, BankTransfer transfer);

    /** Transfers of one user, newest first. */
    List<BankTransfer> findTransfers(long userId, int limit);

    /** Total deposited minus total withdrawn, over the user's whole history. */
    double netDeposits(long userId);

    /** Short description shown at startup, e.g. "SQLite (data/exchange.db)". */
    String describe();
}
