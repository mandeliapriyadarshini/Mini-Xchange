package com.minix.service;

import com.minix.data.InMemoryStorage;
import com.minix.engine.MatchingEngine;
import com.minix.exceptions.InvalidRequestException;
import com.minix.model.BankAccount;
import com.minix.model.HumanTrader;
import com.minix.model.LimitOrder;
import com.minix.model.Side;
import com.minix.model.Stock;
import com.minix.model.TransferType;
import org.junit.Before;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

/** The simulated bank: money moves both ways, limits hold, and deposits are never "profit". */
public class BankServiceTest {

    private InMemoryStorage storage;
    private MatchingEngine engine;
    private BankService bank;
    private PortfolioService portfolios;
    private HumanTrader priya;

    @Before
    public void setUp() throws Exception {
        storage = new InMemoryStorage();
        engine = new MatchingEngine();
        engine.addStock(new Stock("DSRT", "Desert Solar", 100.0));
        bank = new BankService(storage, engine);
        portfolios = new PortfolioService(engine, storage);
        AuthService auth = new AuthService(storage);
        auth.createAccount("priya", "pass1234");
        priya = auth.trader("priya");
        bank.link(priya, "Desert Pearl Bank", "Pocket money");
    }

    @Test
    public void depositMovesMoneyFromBankToTradingCash() throws Exception {
        bank.transfer(priya, TransferType.DEPOSIT, 25_000);
        assertEquals(125_000, priya.getCash(), 0.001);
        assertEquals(BankAccount.STARTING_BALANCE - 25_000, storage.findBankAccount(priya.getId()).getBalance(), 0.001);
    }

    @Test
    public void withdrawalMovesMoneyBack() throws Exception {
        bank.transfer(priya, TransferType.WITHDRAWAL, 10_000);
        assertEquals(90_000, priya.getCash(), 0.001);
        assertEquals(BankAccount.STARTING_BALANCE + 10_000, storage.findBankAccount(priya.getId()).getBalance(), 0.001);
    }

    @Test
    public void cannotDepositMoreThanTheBankHas() throws Exception {
        bank.transfer(priya, TransferType.DEPOSIT, 500_000);   // the whole balance
        try {
            bank.transfer(priya, TransferType.DEPOSIT, 1);
            fail("expected an error");
        } catch (InvalidRequestException expected) {
            assertEquals(600_000, priya.getCash(), 0.001);   // nothing changed
        }
    }

    @Test(expected = InvalidRequestException.class)
    public void cashLockedByAnOpenBuyOrderCannotBeWithdrawn() throws Exception {
        engine.placeOrder(new LimitOrder(priya, "DSRT", Side.BUY, 900, 100));   // locks 90,000 (no sellers)
        bank.transfer(priya, TransferType.WITHDRAWAL, 20_000);                   // only 10,000 is free
    }

    @Test
    public void aDepositIsNotProfit() throws Exception {
        bank.transfer(priya, TransferType.DEPOSIT, 50_000);
        Map<String, Object> s = portfolios.summary(priya);
        assertEquals(150_000, (Double) s.get("totalValue"), 0.001);
        assertEquals(150_000, (Double) s.get("netInvested"), 0.001);
        assertEquals(0, (Double) s.get("totalPnl"), 0.001);
        assertEquals(0, portfolios.returnPct(priya), 0.001);
    }

    @Test
    public void unlinkingKeepsTradingCash() throws Exception {
        bank.transfer(priya, TransferType.DEPOSIT, 5_000);
        bank.unlink(priya);
        assertNull(storage.findBankAccount(priya.getId()));
        assertEquals(105_000, priya.getCash(), 0.001);
    }

    @Test(expected = InvalidRequestException.class)
    public void onlyTheListedPretendBanksCanBeLinked() throws Exception {
        bank.unlink(priya);
        bank.link(priya, "Some Real Bank", "");
    }
}
