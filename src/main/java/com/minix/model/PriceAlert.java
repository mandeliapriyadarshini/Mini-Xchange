package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Tell me when BYTE goes above 430." Belongs to one user and fires at most once.
 */
public class PriceAlert implements JsonSerializable {

    private final long id;
    private final long userId;
    private final String symbol;
    private final AlertCondition condition;
    private final double target;
    private final long createdAt;
    private long triggeredAt;        // 0 while the alert is still waiting
    private double triggeredPrice;

    public PriceAlert(long id, long userId, String symbol, AlertCondition condition, double target,
                      long createdAt, long triggeredAt, double triggeredPrice) {
        this.id = id;
        this.userId = userId;
        this.symbol = symbol;
        this.condition = condition;
        this.target = target;
        this.createdAt = createdAt;
        this.triggeredAt = triggeredAt;
        this.triggeredPrice = triggeredPrice;
    }

    /**
     * Checks a new trade price. If the condition is met for the first time, the alert
     * remembers when and at what price, and returns true (so the caller can notify the user).
     * synchronized: two bot threads can never both "fire" the same alert.
     */
    public synchronized boolean check(double price, long time) {
        if (isTriggered() || !condition.isMet(price, target)) return false;
        triggeredAt = time;
        triggeredPrice = price;
        return true;
    }

    public boolean isTriggered() { return triggeredAt > 0; }
    public long getId() { return id; }
    public long getUserId() { return userId; }
    public String getSymbol() { return symbol; }
    public AlertCondition getCondition() { return condition; }
    public double getTarget() { return target; }
    public long getCreatedAt() { return createdAt; }
    public long getTriggeredAt() { return triggeredAt; }
    public double getTriggeredPrice() { return triggeredPrice; }

    /** A copy with the id the database gave it. */
    public PriceAlert withId(long newId) {
        return new PriceAlert(newId, userId, symbol, condition, target, createdAt, triggeredAt, triggeredPrice);
    }

    public String describe() {
        return String.format("%s %s %.2f", symbol, condition.getVerb(), target);
    }

    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("symbol", symbol);
        m.put("condition", condition);
        m.put("target", target);
        m.put("createdAt", createdAt);
        m.put("triggered", isTriggered());
        m.put("triggeredAt", triggeredAt);
        m.put("triggeredPrice", triggeredPrice);
        return m;
    }
}
