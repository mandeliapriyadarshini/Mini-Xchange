package com.minix.service;

import com.minix.data.Storage;
import com.minix.model.BankTransfer;
import com.minix.data.TradeRecord;
import com.minix.engine.MatchingEngine;
import com.minix.exceptions.InvalidOrderException;
import com.minix.model.HumanTrader;
import com.minix.model.Stock;
import com.minix.model.Trader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Everything the Portfolio page shows, for any trader (yourself or someone you follow):
 *
 *   summary()      cash, holdings at today's prices, profit / loss, allocation by sector
 *   analytics()    realised profit, win rate, most traded stock... worked out by REPLAYING
 *                  the trade history from the first trade to the last
 *   valueHistory() the portfolio's value over time, worked out by replaying the trade
 *                  history BACKWARDS from today, undoing one trade at a time
 *
 * Profit is always measured against the MONEY PUT IN (₹1,00,000 + bank deposits - bank
 * withdrawals), so moving play money in from the simulated bank never counts as profit.
 */
public class PortfolioService {

    private static final int TRADES_READ = 10_000;

    private final MatchingEngine engine;
    private final Storage storage;

    public PortfolioService(MatchingEngine engine, Storage storage) {
        this.engine = engine;
        this.storage = storage;
    }

    // ================================================================ summary

    /**
     * Cash, every holding valued at the current market price, profit / loss and allocation.
     * The engine is locked while reading so a bot trade cannot change numbers halfway.
     */
    public Map<String, Object> summary(Trader t) throws InvalidOrderException {
        synchronized (engine) {
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, Double> bySector = new TreeMap<>();   // TreeMap: sectors in A-Z order
            double holdingsValue = 0;
            double dayPnl = 0;
            for (Map.Entry<String, Integer> h : t.getHoldings().entrySet()) {
                String symbol = h.getKey();
                int qty = h.getValue();
                Stock stock = engine.getStock(symbol);
                double last = stock.getLastPrice();
                double avg = t.getAveragePrice(symbol);
                double value = qty * last;
                holdingsValue += value;
                dayPnl += qty * (last - stock.getOpenPrice());
                bySector.merge(stock.getSector(), value, Double::sum);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("symbol", symbol);
                row.put("name", stock.getName());
                row.put("sector", stock.getSector());
                row.put("quantity", qty);
                row.put("reserved", t.getReservedShares(symbol));
                row.put("avgPrice", avg);
                row.put("lastPrice", last);
                row.put("value", round2(value));
                row.put("pnl", round2((last - avg) * qty));
                row.put("pnlPct", avg == 0 ? 0 : round2((last - avg) / avg * 100));
                row.put("dayChangePct", stock.getChangePercent());
                rows.add(row);
            }
            double total = t.getCash() + holdingsValue;
            for (Map<String, Object> row : rows) {
                row.put("weight", total == 0 ? 0 : round2((Double) row.get("value") / total * 100));
            }
            // biggest position first
            rows.sort((a, b) -> Double.compare((Double) b.get("value"), (Double) a.get("value")));

            List<Map<String, Object>> sectors = new ArrayList<>();
            for (Map.Entry<String, Double> e : bySector.entrySet()) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("sector", e.getKey());
                s.put("value", round2(e.getValue()));
                s.put("weight", total == 0 ? 0 : round2(e.getValue() / total * 100));
                sectors.add(s);
            }
            sectors.sort((a, b) -> Double.compare((Double) b.get("value"), (Double) a.get("value")));

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("username", t.getUsername());
            m.put("cash", t.getCash());
            m.put("reservedCash", t.getReservedCash());
            m.put("availableCash", t.getAvailableCash());
            m.put("cashWeight", total == 0 ? 0 : round2(t.getCash() / total * 100));
            m.put("holdingsValue", round2(holdingsValue));
            m.put("totalValue", round2(total));
            double putIn = netInvested(t);
            m.put("netInvested", round2(putIn));
            m.put("totalPnl", round2(total - putIn));
            m.put("totalPnlPct", round2((total - putIn) / putIn * 100));
            m.put("dayPnl", round2(dayPnl));
            m.put("holdings", rows);
            m.put("sectors", sectors);
            return m;
        }
    }

    /** Money put in: ₹1,00,000 starting cash + deposits - withdrawals (simulated bank). */
    public double netInvested(Trader t) {
        return HumanTrader.STARTING_CASH + storage.netDeposits(t.getId());
    }

    /** Cash + every holding at today's price. */
    public double totalValue(Trader t) {
        synchronized (engine) {
            double total = t.getCash();
            for (Map.Entry<String, Integer> h : t.getHoldings().entrySet()) {
                try {
                    total += h.getValue() * engine.getStock(h.getKey()).getLastPrice();
                } catch (InvalidOrderException e) {
                    // a stock removed from stocks.csv: ignore it
                }
            }
            return round2(total);
        }
    }

    /** Return in % on the money put in. Used by the leaderboard. */
    public double returnPct(Trader t) {
        double putIn = netInvested(t);
        return round2((totalValue(t) - putIn) / putIn * 100);
    }

    // ================================================================ analytics

    /**
     * Replays every trade from oldest to newest, keeping the average buy price of each
     * stock, exactly like Trader.applyBuy / applySell do. Every SELL then has a known
     * profit: (sell price - average buy price) x quantity. That is "realised" profit.
     */
    public Map<String, Object> analytics(Trader t) throws InvalidOrderException {
        List<TradeRecord> trades = new ArrayList<>(storage.findTradesForUser(t.getId(), TRADES_READ));
        Collections.reverse(trades);   // oldest first

        Map<String, Integer> qty = new HashMap<>();
        Map<String, Double> avg = new HashMap<>();
        Map<String, Integer> tradesPerStock = new HashMap<>();
        double realised = 0, bought = 0, sold = 0;
        int buys = 0, sells = 0, wins = 0, losses = 0;

        for (TradeRecord tr : trades) {
            String s = tr.symbol();
            int have = qty.getOrDefault(s, 0);
            double avgPrice = avg.getOrDefault(s, 0.0);
            tradesPerStock.merge(s, 1, Integer::sum);
            if (tr.side().equals("BUY")) {
                buys++;
                bought += tr.value();
                avg.put(s, (have * avgPrice + tr.quantity() * tr.price()) / (have + tr.quantity()));
                qty.put(s, have + tr.quantity());
            } else {
                sells++;
                sold += tr.value();
                double profit = (tr.price() - avgPrice) * tr.quantity();
                realised += profit;
                if (profit >= 0) wins++; else losses++;
                qty.put(s, Math.max(0, have - tr.quantity()));
            }
        }

        Map<String, Object> summary = summary(t);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> holdings = (List<Map<String, Object>>) summary.get("holdings");
        double unrealised = 0;
        Map<String, Object> best = null, worst = null;
        for (Map<String, Object> h : holdings) {
            unrealised += (Double) h.get("pnl");
            double pct = (Double) h.get("pnlPct");
            if (best == null || pct > (Double) best.get("pnlPct")) best = h;
            if (worst == null || pct < (Double) worst.get("pnlPct")) worst = h;
        }
        String mostTraded = null;
        for (Map.Entry<String, Integer> e : tradesPerStock.entrySet()) {
            if (mostTraded == null || e.getValue() > tradesPerStock.get(mostTraded)) mostTraded = e.getKey();
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tradeCount", trades.size());
        m.put("buys", buys);
        m.put("sells", sells);
        m.put("totalBought", round2(bought));
        m.put("totalSold", round2(sold));
        m.put("realisedPnl", round2(realised));
        m.put("unrealisedPnl", round2(unrealised));
        m.put("winRate", wins + losses == 0 ? null : round2(wins * 100.0 / (wins + losses)));
        m.put("mostTraded", mostTraded);
        m.put("mostTradedCount", mostTraded == null ? 0 : tradesPerStock.get(mostTraded));
        m.put("best", best == null ? null : pick(best));
        m.put("worst", worst == null || worst == best ? null : pick(worst));
        m.put("positions", holdings.size());
        m.put("firstTrade", trades.isEmpty() ? null : trades.get(0).time());
        return m;
    }

    private static Map<String, Object> pick(Map<String, Object> holding) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("symbol", holding.get("symbol"));
        m.put("pnlPct", holding.get("pnlPct"));
        m.put("pnl", holding.get("pnl"));
        return m;
    }

    // ================================================================ value over time

    /**
     * The portfolio's total value at `points` moments over the last `minutes` minutes.
     *
     * We only know TODAY's cash and holdings, so we walk back in time: start from today,
     * and every time we pass a trade, undo it (a BUY gave away cash and got shares, so
     * undoing it gives the cash back and removes the shares). At each moment the value
     * is cash + shares x the price at that moment (read from the stock's candles).
     * Bank transfers are undone too (a deposit undone = less cash and less money put in),
     * and each point also carries "i", the money put in at that moment.
     */
    public List<Map<String, Object>> valueHistory(Trader t, int minutes, int points) {
        List<TradeRecord> trades = storage.findTradesForUser(t.getId(), TRADES_READ);   // newest first
        List<BankTransfer> transfers = storage.findTransfers(t.getId(), TRADES_READ);    // newest first
        double invested = netInvested(t);
        synchronized (engine) {
            double cash = t.getCash();
            Map<String, Integer> holdings = new HashMap<>(t.getHoldings());
            Map<String, Stock> stocks = new HashMap<>();
            for (Stock s : engine.getStocks()) stocks.put(s.getSymbol(), s);

            long now = System.currentTimeMillis();
            long step = Math.max(5_000, minutes * 60_000L / points);
            List<Map<String, Object>> result = new ArrayList<>();
            int next = 0;   // index of the next (older) trade still to undo
            int nextTransfer = 0;
            for (int k = 0; k <= points; k++) {
                long time = now - k * step;
                while (next < trades.size() && trades.get(next).time() > time) {
                    TradeRecord tr = trades.get(next++);
                    int sign = tr.side().equals("BUY") ? 1 : -1;
                    cash += sign * tr.value();                               // BUY undone: cash back
                    holdings.merge(tr.symbol(), -sign * tr.quantity(), Integer::sum);   // shares removed
                }
                while (nextTransfer < transfers.size() && transfers.get(nextTransfer).time() > time) {
                    BankTransfer bt = transfers.get(nextTransfer++);
                    cash -= bt.type().cashSign() * bt.amount();       // deposit undone: that cash was not there yet
                    invested -= bt.type().cashSign() * bt.amount();
                }
                double value = cash;
                for (Map.Entry<String, Integer> h : holdings.entrySet()) {
                    Stock s = stocks.get(h.getKey());
                    if (s != null && h.getValue() != 0) value += h.getValue() * s.getPriceAt(time);
                }
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("t", time / 1000);
                point.put("v", round2(value));
                point.put("i", round2(invested));
                result.add(point);
            }
            Collections.reverse(result);   // oldest first, as charts expect
            return result;
        }
    }

    static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
