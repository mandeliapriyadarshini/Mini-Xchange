package com.minix.data;

import com.minix.model.Candle;
import com.minix.model.Stock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Creates believable price history for the hours BEFORE the server started, so every
 * candlestick chart already has something to show when the exchange opens.
 *
 * How: a random walk (each 5-second step moves the price by a small random %), shifted
 * so that it ends exactly at the stock's opening price. Each stock gets its own Random
 * seeded from its symbol, so the same stock gets the same history every run.
 *
 * This history is clearly simulated: it only exists so the charts look alive in the demo.
 */
public final class HistorySeeder {

    private HistorySeeder() { }

    public static void seed(List<Stock> stocks, double hours) {
        long now = System.currentTimeMillis();
        for (Stock s : stocks) {
            s.seedHistory(generate(s, hours, now));
        }
    }

    static List<Candle> generate(Stock stock, double hours, long now) {
        Random random = new Random(stock.getSymbol().hashCode());
        int n = (int) (hours * 3600_000 / Stock.BASE_INTERVAL_MS);
        double volatility = 0.0004 + random.nextDouble() * 0.0008;   // 0.04% - 0.12% per step
        double trend = (random.nextDouble() - 0.5) * 0.00004;        // gentle drift up or down

        // 1. cumulative log-returns of the walk
        double[] walk = new double[n + 1];
        double wave = random.nextDouble() * Math.PI * 2;
        for (int i = 1; i <= n; i++) {
            double swing = Math.sin(wave + i / 400.0) * volatility * 0.15;   // slow up/down cycles
            walk[i] = walk[i - 1] + trend + swing + random.nextGaussian() * volatility;
        }

        // 2. shift the walk so its last value is exactly the opening price
        double end = walk[n];
        long lastSlot = now - (now % Stock.BASE_INTERVAL_MS) - Stock.BASE_INTERVAL_MS;
        List<Candle> candles = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            double open = round2(stock.getOpenPrice() * Math.exp(walk[i - 1] - end));
            double close = round2(stock.getOpenPrice() * Math.exp(walk[i] - end));
            double wick = stock.getOpenPrice() * volatility * random.nextDouble();
            double high = round2(Math.max(open, close) + wick);
            double low = round2(Math.min(open, close) - wick * random.nextDouble());
            long volume = 1 + random.nextInt(20);
            long start = lastSlot - (long) (n - i) * Stock.BASE_INTERVAL_MS;
            candles.add(new Candle(start, open, high, low, close, volume));
        }
        return candles;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
