package com.minix.community;

import com.minix.model.Stock;
import com.minix.model.Trader;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The concrete strategies used by the demo traders. Each one is a small subclass of
 * BaseStrategy (INHERITANCE) that overrides pickBuy() and sometimes pickSell() (OVERRIDING).
 * They are static nested classes because each is only a few lines long.
 */
public final class Strategies {

    private Strategies() { }

    /** Only buys companies from the given sectors, e.g. "Technology". */
    public static class SectorFocus extends BaseStrategy {
        private final Set<String> sectors;

        public SectorFocus(double sellChance, String... sectors) {
            super(sellChance, 0.06, 0.14);
            this.sectors = Set.of(sectors);
        }

        @Override
        protected Stock pickBuy(MarketView market, Random random) {
            List<Stock> matching = new ArrayList<>();
            for (Stock s : market.stocks()) if (sectors.contains(s.getSector())) matching.add(s);
            return randomStock(matching, random);
        }

        @Override
        public String name() {
            return "Sector focus " + sectors;
        }
    }

    /** Buys whatever rose the most recently; sells whatever is falling. */
    public static class Momentum extends BaseStrategy {
        public Momentum() {
            super(0.45, 0.08, 0.18);
        }

        @Override
        protected Stock pickBuy(MarketView market, Random random) {
            Stock best = null;
            for (Stock s : sample(market.stocks(), 10, random)) {
                if (best == null || market.recentChangePct(s) > market.recentChangePct(best)) best = s;
            }
            return best;
        }

        @Override
        protected String pickSell(Trader trader, MarketView market, Random random) {
            String worst = null;
            double worstChange = Double.MAX_VALUE;
            for (String symbol : trader.getHoldings().keySet()) {
                Stock s = find(market, symbol);
                double change = s == null ? 0 : market.recentChangePct(s);
                if (change < worstChange) { worstChange = change; worst = symbol; }
            }
            return worst;
        }

        @Override
        public String name() {
            return "Momentum";
        }
    }

    /** The opposite: buys what fell the most, sells what is up the most against its cost. */
    public static class Contrarian extends BaseStrategy {
        public Contrarian() {
            super(0.3, 0.07, 0.15);
        }

        @Override
        protected Stock pickBuy(MarketView market, Random random) {
            Stock worst = null;
            for (Stock s : sample(market.stocks(), 10, random)) {
                if (worst == null || market.recentChangePct(s) < market.recentChangePct(worst)) worst = s;
            }
            return worst;
        }

        @Override
        protected String pickSell(Trader trader, MarketView market, Random random) {
            String best = null;
            double bestGain = -Double.MAX_VALUE;
            for (String symbol : trader.getHoldings().keySet()) {
                Stock s = find(market, symbol);
                if (s == null) continue;
                double gain = (market.price(s) - trader.getAveragePrice(symbol)) / trader.getAveragePrice(symbol);
                if (gain > bestGain) { bestGain = gain; best = symbol; }
            }
            return best == null ? super.pickSell(trader, market, random) : best;
        }

        @Override
        public String name() {
            return "Contrarian";
        }
    }

    /** Small positions spread over many companies; rarely sells. */
    public static class Diversified extends BaseStrategy {
        public Diversified() {
            super(0.15, 0.04, 0.08);
        }

        @Override
        protected Stock pickBuy(MarketView market, Random random) {
            return randomStock(market.stocks(), random);
        }

        @Override
        public String name() {
            return "Diversified";
        }
    }
}
