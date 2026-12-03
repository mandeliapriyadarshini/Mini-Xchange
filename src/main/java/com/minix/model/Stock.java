package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * A company listed on Mini-Xchange.
 *
 * Nobody "sets" the price. lastPrice is simply the price of the most recent trade,
 * so it moves up and down as buyers and sellers agree on new prices.
 *
 * Every trade is also recorded in a 5-second CANDLE. Larger candles (15s, 1m, 5m) are
 * built on request by merging the 5-second ones, so we only store one series.
 */
public class Stock implements Tradable, JsonSerializable {

    /** Smallest candle size we store: 5 seconds. */
    public static final long BASE_INTERVAL_MS = 5_000;
    /** About 4 hours of 5-second candles. Older ones are dropped. */
    private static final int MAX_CANDLES = 3_000;

    private final String symbol;
    private final String name;
    private final String sector;
    private final double openPrice;
    private double lastPrice;
    private double dayHigh;
    private double dayLow;
    private long volume;
    private long tradeCount;
    // LinkedList: cheap to add at the end and remove from the front
    private final LinkedList<Candle> candles = new LinkedList<>();

    public Stock(String symbol, String name, double openPrice) {
        this(symbol, name, "Other", openPrice);
    }

    public Stock(String symbol, String name, String sector, double openPrice) {
        this.symbol = symbol.toUpperCase();
        this.name = name;
        this.sector = sector;
        this.openPrice = openPrice;
        this.lastPrice = openPrice;
        this.dayHigh = openPrice;
        this.dayLow = openPrice;
    }

    @Override
    public void recordTrade(double price, int quantity) {
        recordTrade(price, quantity, System.currentTimeMillis());
    }

    /** OVERLOADING: same method name, extra parameter (used by tests with a fixed time). */
    public void recordTrade(double price, int quantity, long time) {
        lastPrice = price;
        dayHigh = Math.max(dayHigh, price);
        dayLow = Math.min(dayLow, price);
        volume += quantity;
        tradeCount++;

        long slot = time - (time % BASE_INTERVAL_MS);
        Candle current = candles.peekLast();
        if (current == null || current.getStart() != slot) {
            // first trade in a new 5-second slot: open a new candle at this price
            current = new Candle(slot, price);
            candles.addLast(current);
            if (candles.size() > MAX_CANDLES) candles.removeFirst();
        }
        current.update(price, quantity);
    }

    /**
     * Fills in made-up candles from BEFORE the server started, so the chart is not empty
     * the moment the exchange opens. Called once at startup by HistorySeeder.
     */
    public void seedHistory(List<Candle> past) {
        candles.addAll(0, past);
        while (candles.size() > MAX_CANDLES) candles.removeFirst();
    }

    /**
     * Candles of any size that is a multiple of 5 seconds.
     * Example for 1 minute: every 5-second candle whose start falls in the same minute is
     * merged into one candle. Only the newest `limit` candles are returned.
     */
    public List<Candle> getCandles(int intervalSeconds, int limit) {
        long size = Math.max(BASE_INTERVAL_MS, intervalSeconds * 1000L);
        LinkedList<Candle> result = new LinkedList<>();
        Candle building = null;
        for (Candle c : candles) {
            long slot = c.getStart() - (c.getStart() % size);
            if (building == null || building.getStart() != slot) {
                building = c.copyWithStart(slot);
                result.addLast(building);
                if (result.size() > limit) result.removeFirst();
            } else {
                building.absorb(c);
            }
        }
        return new ArrayList<>(result);
    }

    /** The price at a moment in the past: the close of the last candle that started before it. */
    public double getPriceAt(long time) {
        double price = candles.isEmpty() ? openPrice : candles.getFirst().getOpen();
        // walk backwards from the newest candle: most questions are about recent times
        Iterator<Candle> it = candles.descendingIterator();
        while (it.hasNext()) {
            Candle c = it.next();
            if (c.getStart() <= time) return c.getClose();
        }
        return price;
    }

    /** Last few closing prices at 1-minute spacing, for the small "sparkline" charts. */
    public List<Double> getSparkline(int points) {
        List<Double> closes = new ArrayList<>();
        for (Candle c : getCandles(60, points)) closes.add(c.getClose());
        return closes;
    }

    /** % change since the exchange opened. */
    public double getChangePercent() {
        return Math.round((lastPrice - openPrice) / openPrice * 10000.0) / 100.0;
    }

    @Override public String getSymbol() { return symbol; }
    @Override public String getName() { return name; }
    @Override public double getLastPrice() { return lastPrice; }
    public String getSector() { return sector; }
    public double getOpenPrice() { return openPrice; }
    public double getDayHigh() { return dayHigh; }
    public double getDayLow() { return dayLow; }
    public long getVolume() { return volume; }
    public long getTradeCount() { return tradeCount; }

    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("symbol", symbol);
        m.put("name", name);
        m.put("sector", sector);
        m.put("price", lastPrice);
        m.put("open", openPrice);
        m.put("high", dayHigh);
        m.put("low", dayLow);
        m.put("changePct", getChangePercent());
        m.put("volume", volume);
        return m;
    }
}
