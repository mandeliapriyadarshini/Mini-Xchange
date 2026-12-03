package com.minix.community;

import com.minix.model.Side;
import com.minix.model.Stock;
import com.minix.model.Trader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * ABSTRACT CLASS + TEMPLATE METHOD PATTERN.
 *
 * decide() is written once here and fixes the overall recipe:
 *     "sometimes sell something I own, otherwise buy something, with a sensible amount".
 * The subclasses only fill in the parts that differ: WHICH stock to buy (pickBuy, abstract)
 * and, optionally, which holding to sell (pickSell, overridable).
 */
public abstract class BaseStrategy implements TradingStrategy {

    private final double sellChance;      // how often it sells instead of buying
    private final double minBuyFraction;  // smallest buy, as a fraction of available cash
    private final double maxBuyFraction;  // largest buy

    protected BaseStrategy(double sellChance, double minBuyFraction, double maxBuyFraction) {
        this.sellChance = sellChance;
        this.minBuyFraction = minBuyFraction;
        this.maxBuyFraction = maxBuyFraction;
    }

    /** The template method. final: subclasses cannot change the recipe, only the steps. */
    @Override
    public final Decision decide(Trader trader, MarketView market, Random random) {
        Map<String, Integer> holdings = trader.getHoldings();
        boolean lowOnCash = trader.getAvailableCash() < 8_000;
        if (!holdings.isEmpty() && (lowOnCash || random.nextDouble() < sellChance)) {
            String symbol = pickSell(trader, market, random);
            int available = trader.getAvailableShares(symbol);
            if (available > 0) {
                int qty = Math.max(1, (int) Math.ceil(available * (0.3 + random.nextDouble() * 0.5)));
                return new Decision(symbol, Side.SELL, qty);
            }
            return null;
        }
        Stock stock = pickBuy(market, random);
        if (stock == null) return null;
        double fraction = minBuyFraction + random.nextDouble() * (maxBuyFraction - minBuyFraction);
        int qty = (int) (trader.getAvailableCash() * fraction / market.price(stock));
        return qty > 0 ? new Decision(stock.getSymbol(), Side.BUY, qty) : null;
    }

    /** Which stock to buy next. */
    protected abstract Stock pickBuy(MarketView market, Random random);

    /** Which holding to sell. Default: a random one. Subclasses may override. */
    protected String pickSell(Trader trader, MarketView market, Random random) {
        List<String> owned = new ArrayList<>(trader.getHoldings().keySet());
        return owned.get(random.nextInt(owned.size()));
    }

    // ------------------------------------------------------------ helpers for subclasses

    protected static Stock randomStock(List<Stock> stocks, Random random) {
        return stocks.isEmpty() ? null : stocks.get(random.nextInt(stocks.size()));
    }

    /** A random sample of n stocks (used by momentum and contrarian to compare a few). */
    protected static List<Stock> sample(List<Stock> stocks, int n, Random random) {
        List<Stock> copy = new ArrayList<>(stocks);
        List<Stock> picked = new ArrayList<>();
        while (picked.size() < n && !copy.isEmpty()) picked.add(copy.remove(random.nextInt(copy.size())));
        return picked;
    }

    protected static Stock find(MarketView market, String symbol) {
        for (Stock s : market.stocks()) if (s.getSymbol().equals(symbol)) return s;
        return null;
    }
}
