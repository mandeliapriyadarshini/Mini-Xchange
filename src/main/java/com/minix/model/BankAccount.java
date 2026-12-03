package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A PRETEND bank account linked to a user, for the simulation only.
 *
 * No real bank is ever contacted, and the app never asks for real account details: the
 * banks are made up, and the last four digits are generated randomly. The balance is play
 * money that can be moved into (deposit) or out of (withdraw) the user's trading cash.
 */
public class BankAccount implements JsonSerializable {

    /** Every linked account starts with this much play money. */
    public static final double STARTING_BALANCE = 500_000.00;

    private final long userId;
    private final String bankName;
    private final String nickname;
    private final String lastFour;   // e.g. "4821", shown as •••• 4821
    private double balance;
    private final long linkedAt;

    public BankAccount(long userId, String bankName, String nickname, String lastFour, double balance, long linkedAt) {
        this.userId = userId;
        this.bankName = bankName;
        this.nickname = nickname;
        this.lastFour = lastFour;
        this.balance = balance;
        this.linkedAt = linkedAt;
    }

    /** Takes money out of the bank (for a deposit into trading). @return false if not enough */
    public boolean debit(double amount) {
        if (amount > balance + 1e-9) return false;
        balance = Math.round((balance - amount) * 100.0) / 100.0;
        return true;
    }

    /** Puts money into the bank (from a withdrawal out of trading). */
    public void credit(double amount) {
        balance = Math.round((balance + amount) * 100.0) / 100.0;
    }

    public long getUserId() { return userId; }
    public String getBankName() { return bankName; }
    public String getNickname() { return nickname; }
    public String getLastFour() { return lastFour; }
    public double getBalance() { return balance; }
    public long getLinkedAt() { return linkedAt; }

    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bankName", bankName);
        m.put("nickname", nickname);
        m.put("lastFour", lastFour);
        m.put("balance", balance);
        m.put("linkedAt", linkedAt);
        return m;
    }
}
