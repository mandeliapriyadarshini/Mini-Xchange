package com.minix.service;

import com.minix.data.Storage;
import com.minix.engine.MatchingEngine;
import com.minix.exceptions.InvalidRequestException;
import com.minix.model.BankAccount;
import com.minix.model.BankTransfer;
import com.minix.model.HumanTrader;
import com.minix.model.TransferType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * THE SIMULATED BANK ACCOUNT.
 *
 * Users can "link" one pretend bank and move play money between it and their trading cash.
 * It is a simulation only: the banks below are made up, no real bank is contacted, and we
 * never ask for an account number (the last four digits are generated randomly).
 *
 * Because users can add money, profit is measured against the money they actually put in:
 *     money put in = ₹1,00,000 starting cash + deposits - withdrawals
 * (see PortfolioService.netInvested), so a deposit never looks like profit.
 */
public class BankService {

    /** The pretend banks a user can choose from. */
    public static final List<String> BANKS = List.of(
            "Desert Pearl Bank", "Crescent Savings", "Dune Valley Bank", "Palm Grove Bank", "Starlight Co-op Bank");
    private static final double MAX_TRANSFER = 500_000.00;

    private final Storage storage;
    private final MatchingEngine engine;
    private final Random random = new Random();

    public BankService(Storage storage, MatchingEngine engine) {
        this.storage = storage;
        this.engine = engine;
    }

    /** Everything the Bank page shows. */
    public Map<String, Object> overview(HumanTrader trader) {
        BankAccount account = storage.findBankAccount(trader.getId());
        double net = storage.netDeposits(trader.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("banks", BANKS);
        m.put("account", account);
        m.put("transfers", storage.findTransfers(trader.getId(), 50));
        m.put("startingCash", HumanTrader.STARTING_CASH);
        m.put("netDeposits", net);
        m.put("moneyPutIn", HumanTrader.STARTING_CASH + net);
        m.put("availableCash", trader.getAvailableCash());
        m.put("maxTransfer", MAX_TRANSFER);
        return m;
    }

    public BankAccount link(HumanTrader trader, String bankName, String nickname) throws InvalidRequestException {
        if (bankName == null || !BANKS.contains(bankName)) {
            throw new InvalidRequestException("Choose one of the listed banks.");
        }
        if (storage.findBankAccount(trader.getId()) != null) {
            throw new InvalidRequestException("You already have a linked account. Unlink it first to choose another bank.");
        }
        nickname = nickname == null ? "" : nickname.trim();
        if (nickname.length() > 24) throw new InvalidRequestException("Nickname can be at most 24 characters.");
        String lastFour = String.format("%04d", random.nextInt(10_000));   // made up, never a real number
        BankAccount account = new BankAccount(trader.getId(), bankName, nickname.isEmpty() ? "Savings" : nickname,
                lastFour, BankAccount.STARTING_BALANCE, System.currentTimeMillis());
        storage.saveBankAccount(account);
        return account;
    }

    /** Unlinking keeps your trading cash and your transfer history; only the bank goes away. */
    public void unlink(HumanTrader trader) throws InvalidRequestException {
        if (storage.findBankAccount(trader.getId()) == null) {
            throw new InvalidRequestException("No bank account is linked.");
        }
        storage.deleteBankAccount(trader.getId());
    }

    public BankTransfer transfer(HumanTrader trader, TransferType type, double amount) throws InvalidRequestException {
        amount = Math.round(amount * 100.0) / 100.0;
        if (amount <= 0) throw new InvalidRequestException("Enter an amount more than 0.");
        if (amount > MAX_TRANSFER) throw new InvalidRequestException("You can move at most \u20B95,00,000.00 at a time.");
        BankAccount account = storage.findBankAccount(trader.getId());
        if (account == null) throw new InvalidRequestException("Link a bank account first.");

        // lock the engine: a trade must not change this trader's cash while we move money
        synchronized (engine) {
            String problem = type.apply(account, trader, amount);
            if (problem != null) throw new InvalidRequestException(problem);
            return storage.saveTransfer(trader, account,
                    new BankTransfer(0, trader.getId(), type, amount, account.getBankName(), System.currentTimeMillis()));
        }
    }
}
