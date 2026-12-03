package com.minix.service;

import com.minix.data.Storage;
import com.minix.engine.MatchingEngine;
import com.minix.engine.TradeListener;
import com.minix.exceptions.ExchangeException;
import com.minix.exceptions.InvalidRequestException;
import com.minix.model.AlertCondition;
import com.minix.model.Notification;
import com.minix.model.PriceAlert;
import com.minix.model.Stock;
import com.minix.model.Trade;
import com.minix.model.Trader;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * PRICE ALERTS. A third TradeListener (next to PersistenceListener and LiveFeed):
 * after every trade the engine calls onTrade(), and we check the alerts for that stock.
 *
 * Alerts that have not fired yet are kept in memory, grouped by symbol, so checking a
 * trade only looks at the handful of alerts for that one stock, not every alert.
 * When one fires it is saved as triggered and the user gets a notification.
 */
public class AlertService implements TradeListener {

    private static final int MAX_ACTIVE_PER_USER = 30;

    private final Storage storage;
    private final MatchingEngine engine;
    // symbol -> alerts still waiting. CopyOnWriteArrayList: safe to loop over while
    // another thread (a website request) adds or removes an alert
    private final Map<String, List<PriceAlert>> active = new ConcurrentHashMap<>();

    public AlertService(Storage storage, MatchingEngine engine) {
        this.storage = storage;
        this.engine = engine;
        for (PriceAlert a : storage.findActiveAlerts()) {
            waitingFor(a.getSymbol()).add(a);
        }
    }

    private List<PriceAlert> waitingFor(String symbol) {
        return active.computeIfAbsent(symbol, s -> new CopyOnWriteArrayList<>());
    }

    /**
     * Creates an alert after checking it makes sense.
     * @throws InvalidRequestException if the price is already past the target, etc.
     */
    public PriceAlert create(Trader user, String symbol, AlertCondition condition, double target)
            throws ExchangeException {
        Stock stock = engine.getStock(symbol);   // throws for an unknown symbol
        double price = stock.getLastPrice();
        if (target <= 0) {
            throw new InvalidRequestException("Alert price must be more than 0.");
        }
        if (condition.isMet(price, target)) {
            throw new InvalidRequestException(String.format("%s is already %s %.2f (now %.2f). Pick a %s price.",
                    stock.getSymbol(), condition == AlertCondition.ABOVE ? "at or above" : "at or below",
                    target, price, condition == AlertCondition.ABOVE ? "higher" : "lower"));
        }
        if (countActive(user.getId()) >= MAX_ACTIVE_PER_USER) {
            throw new InvalidRequestException("You can have at most " + MAX_ACTIVE_PER_USER + " active alerts.");
        }
        PriceAlert alert = storage.createAlert(new PriceAlert(0, user.getId(), stock.getSymbol(), condition,
                Math.round(target * 100.0) / 100.0, System.currentTimeMillis(), 0, 0));
        waitingFor(alert.getSymbol()).add(alert);
        return alert;
    }

    public List<PriceAlert> list(Trader user) {
        return storage.findAlerts(user.getId());
    }

    public void delete(Trader user, long alertId) {
        storage.deleteAlert(alertId, user.getId());
        for (List<PriceAlert> list : active.values()) {
            list.removeIf(a -> a.getId() == alertId && a.getUserId() == user.getId());
        }
    }

    private int countActive(long userId) {
        int count = 0;
        for (List<PriceAlert> list : active.values()) {
            for (PriceAlert a : list) if (a.getUserId() == userId) count++;
        }
        return count;
    }

    /** Called by the engine after every trade (inside the engine's lock: keep it quick). */
    @Override
    public void onTrade(Trade trade) {
        List<PriceAlert> list = active.get(trade.getSymbol());
        if (list == null || list.isEmpty()) return;
        for (PriceAlert alert : list) {
            if (alert.check(trade.getPrice(), trade.getTime())) {
                list.remove(alert);
                try {
                    storage.markAlertTriggered(alert);
                    storage.addNotification(alert.getUserId(), Notification.ALERT,
                            String.format("%s %s %.2f. It just traded at %.2f.", alert.getSymbol(),
                                    alert.getCondition().getVerb(), alert.getTarget(), trade.getPrice()));
                } catch (RuntimeException e) {
                    System.err.println("Warning: could not save fired alert: " + e.getMessage());
                }
            }
        }
    }
}
