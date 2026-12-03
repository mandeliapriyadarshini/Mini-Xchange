package com.minix.community;

import com.minix.model.Side;
import com.minix.model.Trader;

import java.util.Random;

/**
 * INTERFACE: how a demo trader decides what to do next.
 *
 * Every demo trader on the Community page has one strategy object. Because they all share
 * this interface, DemoCommunity can call decide() without knowing which strategy it is:
 * polymorphism again. New strategies can be added without changing DemoCommunity.
 */
public interface TradingStrategy {

    /** What a strategy wants to do: buy or sell some shares of one stock. (Java record) */
    record Decision(String symbol, Side side, int quantity) { }

    /** @return the next trade, or null to do nothing this time */
    Decision decide(Trader trader, MarketView market, Random random);

    /** A short label such as "Momentum", printed in the startup log. */
    String name();
}
