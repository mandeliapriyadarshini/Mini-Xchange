package com.minix.service;

import com.minix.data.FollowRecord;
import com.minix.data.Storage;
import com.minix.data.TradeRecord;
import com.minix.data.UserRecord;
import com.minix.exceptions.ExchangeException;
import com.minix.exceptions.InvalidRequestException;
import com.minix.exceptions.NotFoundException;
import com.minix.model.FollowStatus;
import com.minix.model.HumanTrader;
import com.minix.model.Notification;
import com.minix.model.UserProfile;
import com.minix.model.Visibility;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * THE COMMUNITY: following other traders and looking at their portfolios.
 *
 * It works like Instagram:
 *   - PUBLIC account  : anyone can see the portfolio; "Follow" is instant
 *   - PRIVATE account : "Follow" sends a request; only accepted followers can see it
 *   - ONLY_ME account : nobody else can see it, and it is hidden from Discover
 * The rule itself lives in the Visibility enum (canView / followNeedsApproval), so this
 * class never needs an if-else over the three options.
 *
 * A user can also hide rupee amounts (showAmounts = false): others then see only
 * percentages (weights, % profit), which is enforced here on the server, not in the browser.
 */
public class SocialService {

    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    /** JSON keys that contain rupee amounts or share counts, removed when amounts are hidden. */
    private static final Set<String> AMOUNT_KEYS = Set.of("cash", "reservedCash", "availableCash",
            "holdingsValue", "totalValue", "totalPnl", "dayPnl", "quantity", "reserved", "value", "pnl",
            "totalBought", "totalSold", "realisedPnl", "unrealisedPnl", "netInvested");

    private final Storage storage;
    private final AuthService auth;
    private final PortfolioService portfolios;

    public SocialService(Storage storage, AuthService auth, PortfolioService portfolios) {
        this.storage = storage;
        this.auth = auth;
        this.portfolios = portfolios;
    }

    // ================================================================ permissions

    private UserProfile profileOf(String username) throws NotFoundException {
        UserRecord user = username == null ? null : storage.findUser(username.trim());
        if (user == null) throw new NotFoundException("No trader called '" + username + "'.");
        return storage.findProfile(user.id());
    }

    /** The single place that decides whether `viewer` may see `target`'s portfolio. */
    public boolean canView(HumanTrader viewer, UserProfile target) {
        boolean isOwner = viewer.getId() == target.userId();
        boolean approved = storage.findFollow(viewer.getId(), target.userId()) == FollowStatus.ACCEPTED;
        return target.visibility().canView(isOwner, approved);
    }

    // ================================================================ following

    /** @return "FOLLOWING" if it was instant, "REQUESTED" if the other person must accept */
    public String follow(HumanTrader viewer, String username) throws ExchangeException {
        UserProfile target = profileOf(username);
        if (target.userId() == viewer.getId()) {
            throw new InvalidRequestException("You cannot follow yourself.");
        }
        FollowStatus existing = storage.findFollow(viewer.getId(), target.userId());
        if (existing != null) {
            return existing == FollowStatus.ACCEPTED ? "FOLLOWING" : "REQUESTED";
        }
        if (target.visibility().followNeedsApproval()) {
            storage.saveFollow(viewer.getId(), target.userId(), FollowStatus.PENDING);
            storage.addNotification(target.userId(), Notification.FOLLOW_REQUEST,
                    "@" + viewer.getUsername() + " wants to follow you and see your portfolio.");
            return "REQUESTED";
        }
        storage.saveFollow(viewer.getId(), target.userId(), FollowStatus.ACCEPTED);
        storage.addNotification(target.userId(), Notification.NEW_FOLLOWER,
                "@" + viewer.getUsername() + " started following you.");
        return "FOLLOWING";
    }

    /** Unfollow, or cancel a request that has not been answered yet. */
    public void unfollow(HumanTrader viewer, String username) throws ExchangeException {
        storage.deleteFollow(viewer.getId(), profileOf(username).userId());
    }

    /** Accept or decline someone's follow request. */
    public void respond(HumanTrader viewer, String requester, boolean accept) throws ExchangeException {
        UserProfile from = profileOf(requester);
        if (storage.findFollow(from.userId(), viewer.getId()) != FollowStatus.PENDING) {
            throw new InvalidRequestException("There is no pending request from @" + from.username() + ".");
        }
        if (accept) {
            acceptRequest(from.userId(), viewer);
        } else {
            storage.deleteFollow(from.userId(), viewer.getId());
        }
    }

    private void acceptRequest(long requesterId, HumanTrader accepter) {
        storage.saveFollow(requesterId, accepter.getId(), FollowStatus.ACCEPTED);
        storage.addNotification(requesterId, Notification.FOLLOW_ACCEPTED,
                "@" + accepter.getUsername() + " accepted your follow request. You can now see their portfolio.");
    }

    /** Remove someone who follows you (they can ask again later). */
    public void removeFollower(HumanTrader viewer, String follower) throws ExchangeException {
        storage.deleteFollow(profileOf(follower).userId(), viewer.getId());
    }

    /** Accepts every request still waiting for this user. Used by the demo traders. */
    public int acceptAllPending(HumanTrader user) {
        int count = 0;
        for (FollowRecord f : storage.findFollowers(user.getId())) {
            if (f.status() == FollowStatus.PENDING) {
                acceptRequest(f.followerId(), user);
                count++;
            }
        }
        return count;
    }

    // ================================================================ profile page

    public Map<String, Object> profile(HumanTrader viewer, String username) throws ExchangeException {
        UserProfile target = profileOf(username);
        boolean isMe = target.userId() == viewer.getId();
        boolean canView = canView(viewer, target);
        boolean hide = !isMe && !target.showAmounts();

        Map<String, Object> m = card(viewer, target);
        m.put("followingCount", countFollows(storage.findFollowing(target.userId())));
        m.put("followsYou", storage.findFollow(target.userId(), viewer.getId()) == FollowStatus.ACCEPTED);
        m.put("amountsHidden", hide);
        if (canView) {
            HumanTrader trader = auth.trader(target.username());
            Map<String, Object> summary = portfolios.summary(trader);
            Map<String, Object> analytics = portfolios.analytics(trader);
            List<Map<String, Object>> history = portfolios.valueHistory(trader, 180, 120);
            List<Object> trades = new ArrayList<>();
            for (TradeRecord t : storage.findTradesForUser(target.userId(), 25)) trades.add(t.toJson());
            for (Map<String, Object> p : history) {
                double invested = (Double) p.remove("i");   // money put in: private, never sent to others
                if (hide) {                                 // rupees -> % return on the money put in
                    p.put("v", PortfolioService.round2(((Double) p.get("v") - invested) / invested * 100));
                }
            }
            m.put("portfolio", hide ? stripAmounts(summary) : summary);
            m.put("analytics", hide ? stripAmounts(analytics) : analytics);
            m.put("history", history);
            m.put("historyIsPercent", hide);
            m.put("trades", hide ? stripAmounts(trades) : trades);
        }
        return m;
    }

    /** The short version of a profile used in lists (Discover, followers...). */
    private Map<String, Object> card(HumanTrader viewer, UserProfile p) throws NotFoundException {
        boolean canView = canView(viewer, p);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", p.username());
        m.put("displayName", p.shownName());
        m.put("bio", p.bio() == null ? "" : p.bio());
        m.put("color", p.avatarColor());
        m.put("visibility", p.visibility());
        m.put("visibilityLabel", p.visibility().getLabel());
        m.put("joined", p.createdAt());
        m.put("isMe", p.userId() == viewer.getId());
        m.put("relation", relation(viewer.getId(), p.userId()));
        m.put("followers", countFollows(storage.findFollowers(p.userId())));
        m.put("canView", canView);
        if (canView) {
            HumanTrader trader = auth.trader(p.username());
            m.put("returnPct", portfolios.returnPct(trader));
            m.put("positions", trader.getHoldings().size());
        }
        return m;
    }

    /** "NONE", "REQUESTED" or "FOLLOWING", from the viewer's side. */
    private String relation(long viewerId, long targetId) {
        FollowStatus s = storage.findFollow(viewerId, targetId);
        return s == null ? "NONE" : s == FollowStatus.ACCEPTED ? "FOLLOWING" : "REQUESTED";
    }

    private static int countFollows(List<FollowRecord> list) {
        int n = 0;
        for (FollowRecord f : list) if (f.status() == FollowStatus.ACCEPTED) n++;
        return n;
    }

    /** RECURSION: walks maps and lists, dropping every key listed in AMOUNT_KEYS. */
    @SuppressWarnings("unchecked")
    private static <T> T stripAmounts(T value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                if (!AMOUNT_KEYS.contains(key)) copy.put(key, stripAmounts(e.getValue()));
            }
            return (T) copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object o : list) copy.add(stripAmounts(o));
            return (T) copy;
        }
        return value;
    }

    // ================================================================ lists

    /** Everyone you could follow (hidden "only me" accounts are left out). */
    public List<Map<String, Object>> discover(HumanTrader viewer, String query) throws NotFoundException {
        String q = query == null ? "" : query.trim().toLowerCase();
        List<Map<String, Object>> list = new ArrayList<>();
        for (UserRecord u : storage.listUsers()) {
            UserProfile p = storage.findProfile(u.id());
            if (p.userId() == viewer.getId() || p.visibility() == Visibility.ONLY_ME) continue;
            if (!q.isEmpty() && !p.username().toLowerCase().contains(q)
                    && !p.shownName().toLowerCase().contains(q)) continue;
            list.add(card(viewer, p));
        }
        // most followed first
        list.sort(Comparator.comparingInt((Map<String, Object> c) -> (Integer) c.get("followers")).reversed());
        return list;
    }

    /** Ranked by return, among the portfolios this viewer is allowed to see (including their own). */
    public List<Map<String, Object>> leaderboard(HumanTrader viewer) throws NotFoundException {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (UserRecord u : storage.listUsers()) {
            UserProfile p = storage.findProfile(u.id());
            if (!canView(viewer, p)) continue;
            HumanTrader trader = auth.trader(p.username());
            boolean showValue = p.userId() == viewer.getId() || p.showAmounts();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("username", p.username());
            row.put("displayName", p.shownName());
            row.put("color", p.avatarColor());
            row.put("isMe", p.userId() == viewer.getId());
            row.put("returnPct", portfolios.returnPct(trader));
            row.put("positions", trader.getHoldings().size());
            row.put("totalValue", showValue ? portfolios.totalValue(trader) : null);
            rows.add(row);
        }
        rows.sort(Comparator.comparingDouble((Map<String, Object> r) -> (Double) r.get("returnPct")).reversed());
        for (int i = 0; i < rows.size(); i++) rows.get(i).put("rank", i + 1);
        return rows;
    }

    /** Recent trades of the people you follow (and are allowed to see), newest first. */
    public List<Map<String, Object>> feed(HumanTrader viewer) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (FollowRecord f : storage.findFollowing(viewer.getId())) {
            if (f.status() != FollowStatus.ACCEPTED) continue;
            UserProfile p = storage.findProfile(f.followeeId());
            if (p == null || !canView(viewer, p)) continue;
            Map<String, Object> previous = null;
            for (TradeRecord t : storage.findTradesForUser(p.userId(), 30)) {   // newest first
                // one market order that filled against several sellers = several trades a few
                // milliseconds apart; show them as ONE line with the total quantity
                if (previous != null && previous.get("symbol").equals(t.symbol()) && previous.get("side").equals(t.side())
                        && (Long) previous.get("time") - t.time() < 10_000) {
                    int qty = (Integer) previous.get("q") + t.quantity();
                    double value = (Double) previous.get("v") + t.value();
                    previous.put("q", qty);
                    previous.put("v", value);
                    previous.put("price", PortfolioService.round2(value / qty));   // average price
                    if (p.showAmounts()) {
                        previous.put("quantity", qty);
                        previous.put("value", PortfolioService.round2(value));
                    }
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("time", t.time());
                item.put("username", p.username());
                item.put("displayName", p.shownName());
                item.put("color", p.avatarColor());
                item.put("side", t.side());
                item.put("symbol", t.symbol());
                item.put("price", t.price());
                item.put("q", t.quantity());   // working totals, removed below
                item.put("v", t.value());
                if (p.showAmounts()) {
                    item.put("quantity", t.quantity());
                    item.put("value", t.value());
                }
                items.add(item);
                previous = item;
            }
        }
        for (Map<String, Object> item : items) {
            item.remove("q");
            item.remove("v");
        }
        items.sort(Comparator.comparingLong((Map<String, Object> i) -> (Long) i.get("time")).reversed());
        return items.size() > 60 ? new ArrayList<>(items.subList(0, 60)) : items;
    }

    /** Requests waiting for you, your followers, and who you follow. */
    public Map<String, Object> network(HumanTrader viewer) throws NotFoundException {
        List<Map<String, Object>> requests = new ArrayList<>();
        List<Map<String, Object>> followers = new ArrayList<>();
        List<Map<String, Object>> following = new ArrayList<>();
        for (FollowRecord f : storage.findFollowers(viewer.getId())) {
            Map<String, Object> c = card(viewer, storage.findProfile(f.followerId()));
            c.put("since", f.time());
            (f.status() == FollowStatus.PENDING ? requests : followers).add(c);
        }
        for (FollowRecord f : storage.findFollowing(viewer.getId())) {
            Map<String, Object> c = card(viewer, storage.findProfile(f.followeeId()));
            c.put("since", f.time());
            following.add(c);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requests", requests);
        m.put("followers", followers);
        m.put("following", following);
        return m;
    }

    // ================================================================ settings

    public Map<String, Object> settings(HumanTrader user) {
        UserProfile p = storage.findProfile(user.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", p.username());
        m.put("displayName", p.displayName() == null ? "" : p.displayName());
        m.put("bio", p.bio() == null ? "" : p.bio());
        m.put("color", p.avatarColor());
        m.put("visibility", p.visibility());
        m.put("showAmounts", p.showAmounts());
        m.put("joined", p.createdAt());
        List<Map<String, Object>> options = new ArrayList<>();
        for (Visibility v : Visibility.values()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("value", v.name());
            o.put("label", v.getLabel());
            o.put("description", v.getDescription());
            options.add(o);
        }
        m.put("visibilityOptions", options);
        return m;
    }

    public void updateSettings(HumanTrader user, String displayName, String bio, String color,
                               String visibility, boolean showAmounts) throws InvalidRequestException {
        displayName = displayName == null ? "" : displayName.trim();
        bio = bio == null ? "" : bio.trim();
        if (displayName.length() > 30) throw new InvalidRequestException("Display name can be at most 30 characters.");
        if (bio.length() > 160) throw new InvalidRequestException("Bio can be at most 160 characters.");
        if (color == null || !COLOR.matcher(color).matches()) color = UserProfile.DEFAULT_COLOR;

        UserProfile old = storage.findProfile(user.getId());
        Visibility newVisibility = Visibility.parse(visibility);
        storage.updateProfile(user.getId(), displayName, bio, color, newVisibility, showAmounts);
        // switching from private to public: the waiting requests no longer need approval
        if (old.visibility().followNeedsApproval() && !newVisibility.followNeedsApproval()) {
            acceptAllPending(user);
        }
    }
}
