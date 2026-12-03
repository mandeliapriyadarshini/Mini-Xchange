package com.minix.model;

/**
 * The two kinds of price alert. Another ENUM WITH AN ABSTRACT METHOD: each constant knows
 * how to test itself, so PriceAlert just calls condition.isMet(price, target).
 */
public enum AlertCondition {

    ABOVE("rose above") {
        @Override
        public boolean isMet(double price, double target) {
            return price >= target;
        }
    },

    BELOW("fell below") {
        @Override
        public boolean isMet(double price, double target) {
            return price <= target;
        }
    };

    private final String verb;

    AlertCondition(String verb) {
        this.verb = verb;
    }

    public abstract boolean isMet(double price, double target);

    /** Used in notification text, e.g. "BYTE rose above 430.00". */
    public String getVerb() {
        return verb;
    }
}
