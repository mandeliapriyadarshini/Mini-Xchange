package com.minix.service;

import com.minix.data.InMemoryStorage;
import com.minix.engine.MatchingEngine;
import com.minix.exceptions.InvalidRequestException;
import com.minix.model.AlertCondition;
import com.minix.model.HumanTrader;
import com.minix.model.LimitOrder;
import com.minix.model.PriceAlert;
import com.minix.model.Side;
import com.minix.model.Stock;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Price alerts fire once, on a real trade, and make a notification. */
public class AlertServiceTest {

    private InMemoryStorage storage;
    private MatchingEngine engine;
    private AlertService alerts;
    private HumanTrader alice, bob;

    @Before
    public void setUp() throws Exception {
        storage = new InMemoryStorage();
        engine = new MatchingEngine();
        engine.addStock(new Stock("DSRT", "Desert Solar", 100.0));
        alerts = new AlertService(storage, engine);
        engine.addListener(alerts);
        alice = new HumanTrader(storage.createUser("alice", "x", 100_000).id(), "alice", 100_000);
        bob = new HumanTrader(storage.createUser("bob", "x", 100_000).id(), "bob", 100_000);
        bob.restoreHolding("DSRT", 1000, 90);
    }

    private void trade(double price) throws Exception {
        engine.placeOrder(new LimitOrder(bob, "DSRT", Side.SELL, 1, price));
        engine.placeOrder(new LimitOrder(alice, "DSRT", Side.BUY, 1, price));
    }

    @Test
    public void aboveAlertFiresWhenATradeReachesTheTarget() throws Exception {
        alerts.create(alice, "DSRT", AlertCondition.ABOVE, 105);
        trade(104);
        assertFalse(alerts.list(alice).get(0).isTriggered());
        trade(105.5);
        PriceAlert a = alerts.list(alice).get(0);
        assertTrue(a.isTriggered());
        assertEquals(105.5, a.getTriggeredPrice(), 0.001);
        assertEquals(1, storage.findNotifications(alice.getId(), 0, 10).size());
    }

    @Test
    public void anAlertFiresOnlyOnce() throws Exception {
        alerts.create(alice, "DSRT", AlertCondition.BELOW, 95);
        trade(94);
        trade(93);
        trade(92);
        assertEquals(1, storage.findNotifications(alice.getId(), 0, 10).size());
    }

    @Test(expected = InvalidRequestException.class)
    public void anAlertThatIsAlreadyTrueIsRejected() throws Exception {
        alerts.create(alice, "DSRT", AlertCondition.ABOVE, 99);   // price is already 100
    }

    @Test
    public void deletedAlertsDoNotFire() throws Exception {
        PriceAlert a = alerts.create(alice, "DSRT", AlertCondition.ABOVE, 101);
        alerts.delete(alice, a.getId());
        trade(102);
        assertTrue(alerts.list(alice).isEmpty());
        assertTrue(storage.findNotifications(alice.getId(), 0, 10).isEmpty());
    }
}
