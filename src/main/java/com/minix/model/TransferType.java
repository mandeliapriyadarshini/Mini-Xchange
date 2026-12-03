package com.minix.model;

/**
 * Moving play money between the pretend bank and trading cash.
 *
 * Another ENUM WITH AN ABSTRACT METHOD: each direction knows how to move the money and what
 * can go wrong, so BankService just calls type.apply(bank, trader, amount).
 */
public enum TransferType {

    /** Bank -> trading cash. */
    DEPOSIT {
        @Override
        public String apply(BankAccount bank, Trader trader, double amount) {
            if (!bank.debit(amount)) {
                return String.format("Your bank only has \u20B9%,.2f.", bank.getBalance());
            }
            trader.depositCash(amount);
            return null;
        }

        @Override
        public int cashSign() {
            return 1;
        }
    },

    /** Trading cash -> bank. */
    WITHDRAWAL {
        @Override
        public String apply(BankAccount bank, Trader trader, double amount) {
            if (!trader.withdrawCash(amount)) {
                return String.format("You only have \u20B9%,.2f of available cash (cash locked by open buy orders can't be withdrawn).",
                        trader.getAvailableCash());
            }
            bank.credit(amount);
            return null;
        }

        @Override
        public int cashSign() {
            return -1;
        }
    };

    /**
     * Moves the money.
     * @return null if it worked, otherwise the reason it could not happen (nothing is changed)
     */
    public abstract String apply(BankAccount bank, Trader trader, double amount);

    /** +1 if trading cash goes up (deposit), -1 if it goes down (withdrawal). */
    public abstract int cashSign();
}
