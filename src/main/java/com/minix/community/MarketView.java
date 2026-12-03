package com.minix.community;

import com.minix.model.Stock;

import java.util.List;

/**
 * What a strategy is allowed to look at: the stocks, their price, and how much they moved
 * recently. Two implementations:
 *   - live()       : prices right now (used while the exchange is running)
 *   - at(time)     : prices at a moment in the past (used to create the demo traders'
 *                    history when the database is first set up)
 * Strategies never know which one they got, so the same code works for both.
 */
public interface MarketView {

    List<Stock> stocks();

    double price(Stock stock);

    /** % change over the last 30 minutes. */
    double recentChangePct(Stock stock);

    long THIRTY_MINUTES = 30 * 60_000L;

    /** STATIC FACTORY METHOD returning an anonymous class: the market as it is now. */
    static MarketView live(List<Stock> stocks) {
        return new MarketView() {
            @Override public List<Stock> stocks() { return stocks; }
            @Override public double price(Stock s) { return s.getLastPrice(); }
            @Override public double recentChangePct(Stock s) {
                double before = s.getPriceAt(System.currentTimeMillis() - THIRTY_MINUTES);
                return (s.getLastPrice() - before) / before * 100;
            }
        };
    }

    /** The market as it was at `time` (milliseconds). */
    static MarketView at(List<Stock> stocks, long time) {
        return new MarketView() {
            @Override public List<Stock> stocks() { return stocks; }
            @Override public double price(Stock s) { return s.getPriceAt(time); }
            @Override public double recentChangePct(Stock s) {
                double before = s.getPriceAt(time - THIRTY_MINUTES);
                return (s.getPriceAt(time) - before) / before * 100;
            }
        };
    }
}
