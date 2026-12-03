package com.minix.service;

import com.minix.data.InMemoryStorage;
import com.minix.engine.MatchingEngine;
import com.minix.model.HumanTrader;
import com.minix.model.Side;
import com.minix.model.Stock;
import com.minix.model.Trade;
import com.minix.model.Trader;
import com.minix.model.Visibility;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Following, private accounts, "only me", hidden amounts, and the portfolio maths. */
public class SocialServiceTest {

    private InMemoryStorage storage;
    private MatchingEngine engine;
    private AuthService auth;
    private PortfolioService portfolios;
    private SocialService social;
    private HumanTrader priya, sara;

    @Before
    public void setUp() throws Exception {
        storage = new InMemoryStorage();
        engine = new MatchingEngine();
        engine.addStock(new Stock("DSRT", "Desert Solar", "Energy", 100.0));
        auth = new AuthService(storage);
        portfolios = new PortfolioService(engine, storage);
        social = new SocialService(storage, auth, portfolios);
        auth.createAccount("priya", "pass1234");
        auth.createAccount("sara", "pass1234");
        priya = auth.trader("priya");
        sara = auth.trader("sara");
    }

    private void setVisibility(HumanTrader t, Visibility v, boolean showAmounts) throws Exception {
        social.updateSettings(t, t.getUsername(), "", "#22c55e", v.name(), showAmounts);
    }

    @Test
    public void followingAPublicAccountIsInstant() throws Exception {
        assertEquals("FOLLOWING", social.follow(priya, "sara"));
        assertTrue((Boolean) social.profile(priya, "sara").get("canView"));
    }

    @Test
    public void aPrivateAccountMustAcceptFirst() throws Exception {
        setVisibility(sara, Visibility.PRIVATE, true);
        assertEquals("REQUESTED", social.follow(priya, "sara"));
        Map<String, Object> before = social.profile(priya, "sara");
        assertFalse((Boolean) before.get("canView"));
        assertNull(before.get("portfolio"));   // the server does not even send it

        social.respond(sara, "priya", true);
        assertTrue((Boolean) social.profile(priya, "sara").get("canView"));
    }

    @Test
    public void onlyMeIsHiddenEvenFromFollowersAndFromDiscover() throws Exception {
        social.follow(priya, "sara");
        setVisibility(sara, Visibility.ONLY_ME, true);
        assertFalse((Boolean) social.profile(priya, "sara").get("canView"));
        assertTrue(social.discover(priya, "").isEmpty());
    }

    @Test
    public void switchingToPublicAcceptsWaitingRequests() throws Exception {
        setVisibility(sara, Visibility.PRIVATE, true);
        social.follow(priya, "sara");
        setVisibility(sara, Visibility.PUBLIC, true);
        assertEquals("FOLLOWING", social.profile(priya, "sara").get("relation"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void hiddenAmountsRemoveRupeesButKeepPercentages() throws Exception {
        sara.applyBuy("DSRT", 10, 100);
        setVisibility(sara, Visibility.PUBLIC, false);
        Map<String, Object> portfolio = (Map<String, Object>) social.profile(priya, "sara").get("portfolio");
        assertFalse(portfolio.containsKey("totalValue"));
        assertFalse(portfolio.containsKey("cash"));
        Map<String, Object> holding = ((List<Map<String, Object>>) portfolio.get("holdings")).get(0);
        assertFalse(holding.containsKey("quantity"));
        assertTrue(holding.containsKey("weight"));
        assertTrue(portfolio.containsKey("totalPnlPct"));
        // the owner still sees everything
        assertTrue(((Map<String, Object>) social.profile(sara, "sara").get("portfolio")).containsKey("totalValue"));
    }

    @Test
    public void realisedProfitComesFromReplayingTrades() throws Exception {
        Trader market = new Trader(-1, "Bot", 0) {
            @Override public boolean isBot() { return true; }
        };
        long t = System.currentTimeMillis() - 60_000;
        // buy 10 at 100, buy 10 at 110 (average 105), sell 5 at 120 -> profit (120 - 105) x 5 = 75
        record(priya, market, Side.BUY, 10, 100, t);
        record(priya, market, Side.BUY, 10, 110, t + 1000);
        record(priya, market, Side.SELL, 5, 120, t + 2000);
        Map<String, Object> a = portfolios.analytics(priya);
        assertEquals(75.0, (Double) a.get("realisedPnl"), 0.001);
        assertEquals(100.0, (Double) a.get("winRate"), 0.001);
        assertEquals(3, a.get("tradeCount"));
    }

    @Test
    public void valueHistoryStartsAtTheStartingCashBeforeAnyTrade() throws Exception {
        Trader market = new Trader(-1, "Bot", 0) {
            @Override public boolean isBot() { return true; }
        };
        record(priya, market, Side.BUY, 50, 100, System.currentTimeMillis() - 10_000);
        List<Map<String, Object>> history = portfolios.valueHistory(priya, 60, 30);
        assertEquals(HumanTrader.STARTING_CASH, (Double) history.get(0).get("v"), 0.001);
    }

    private void record(HumanTrader who, Trader market, Side side, int qty, double price, long time) {
        if (side == Side.BUY) who.applyBuy("DSRT", qty, price); else who.applySell("DSRT", qty, price);
        storage.saveTrade(new Trade(0, "DSRT", price, qty, side == Side.BUY ? who : market,
                side == Side.BUY ? market : who, side, time));
    }
}
