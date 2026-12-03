package com.minix.model;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

/** Candlesticks: trades go into 5-second candles, which merge into bigger ones. */
public class StockCandleTest {

    private static final long T0 = 1_800_000_000_000L;   // a fixed time that is a whole minute

    @Test
    public void tradesInTheSameFiveSecondsShareOneCandle() {
        Stock s = new Stock("TEST", "Test Co", 100);
        s.recordTrade(100, 5, T0);
        s.recordTrade(103, 2, T0 + 1_000);
        s.recordTrade(99, 1, T0 + 2_000);
        s.recordTrade(101, 4, T0 + 4_999);

        List<Candle> candles = s.getCandles(5, 100);
        assertEquals(1, candles.size());
        Candle c = candles.get(0);
        assertEquals(100, c.getOpen(), 0.001);    // first trade
        assertEquals(103, c.getHigh(), 0.001);
        assertEquals(99, c.getLow(), 0.001);
        assertEquals(101, c.getClose(), 0.001);   // last trade
        assertEquals(12, c.getVolume());
    }

    @Test
    public void oneMinuteCandlesAreBuiltFromFiveSecondOnes() {
        Stock s = new Stock("TEST", "Test Co", 100);
        s.recordTrade(100, 1, T0);              // minute 1
        s.recordTrade(110, 1, T0 + 20_000);     // minute 1, a different 5s candle
        s.recordTrade(95, 1, T0 + 50_000);      // minute 1
        s.recordTrade(97, 1, T0 + 65_000);      // minute 2

        assertEquals(4, s.getCandles(5, 100).size());
        List<Candle> minutes = s.getCandles(60, 100);
        assertEquals(2, minutes.size());
        assertEquals(100, minutes.get(0).getOpen(), 0.001);
        assertEquals(110, minutes.get(0).getHigh(), 0.001);
        assertEquals(95, minutes.get(0).getLow(), 0.001);
        assertEquals(95, minutes.get(0).getClose(), 0.001);
        assertEquals(3, minutes.get(0).getVolume());
        assertEquals(97, minutes.get(1).getClose(), 0.001);
    }

    @Test
    public void limitKeepsOnlyTheNewestCandles() {
        Stock s = new Stock("TEST", "Test Co", 100);
        for (int i = 0; i < 10; i++) s.recordTrade(100 + i, 1, T0 + i * 5_000L);
        List<Candle> last3 = s.getCandles(5, 3);
        assertEquals(3, last3.size());
        assertEquals(109, last3.get(2).getClose(), 0.001);
    }

    @Test
    public void priceAtAPastMomentIsTheCloseOfThatCandle() {
        Stock s = new Stock("TEST", "Test Co", 100);
        s.recordTrade(100, 1, T0);
        s.recordTrade(120, 1, T0 + 60_000);
        assertEquals(100, s.getPriceAt(T0 + 30_000), 0.001);
        assertEquals(120, s.getPriceAt(T0 + 90_000), 0.001);
        assertEquals(100, s.getPriceAt(T0 - 999_999), 0.001);   // before any candle: the first open
    }
}
