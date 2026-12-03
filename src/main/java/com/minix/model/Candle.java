package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One candle on a candlestick chart: what happened to the price during a fixed time slot.
 *
 *   open  = first trade price in the slot      high = highest price in the slot
 *   close = last trade price in the slot       low  = lowest price in the slot
 *   volume = number of shares traded in the slot
 *
 * A green candle means close >= open (price went up during the slot), red means it went down.
 */
public class Candle implements JsonSerializable {

    private final long start;   // start of the time slot, in milliseconds
    private final double open;
    private double high;
    private double low;
    private double close;
    private long volume;

    public Candle(long start, double open) {
        this(start, open, open, open, open, 0);
    }

    public Candle(long start, double open, double high, double low, double close, long volume) {
        this.start = start;
        this.open = open;
        this.high = high;
        this.low = low;
        this.close = close;
        this.volume = volume;
    }

    /** A new trade happened inside this candle's time slot. */
    public void update(double price, long quantity) {
        high = Math.max(high, price);
        low = Math.min(low, price);
        close = price;
        volume += quantity;
    }

    /**
     * Folds a later candle into this one. Used to build e.g. a 1-minute candle out of
     * twelve 5-second candles: keep our open, take the later close, widen high/low.
     */
    public void absorb(Candle later) {
        high = Math.max(high, later.high);
        low = Math.min(low, later.low);
        close = later.close;
        volume += later.volume;
    }

    public Candle copyWithStart(long newStart) {
        return new Candle(newStart, open, high, low, close, volume);
    }

    public long getStart() { return start; }
    public double getOpen() { return open; }
    public double getHigh() { return high; }
    public double getLow() { return low; }
    public double getClose() { return close; }
    public long getVolume() { return volume; }

    /** Short keys keep the JSON small: there can be hundreds of candles per chart. */
    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", start / 1000);   // the chart library wants seconds
        m.put("o", open);
        m.put("h", high);
        m.put("l", low);
        m.put("c", close);
        m.put("v", volume);
        return m;
    }
}
