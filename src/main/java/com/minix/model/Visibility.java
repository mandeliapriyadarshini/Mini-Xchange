package com.minix.model;

/**
 * Who may see a user's portfolio. Chosen by the user on the Settings page.
 *
 * ENUM WITH ABSTRACT METHODS: each constant gives its own answer to canView(), so the
 * rest of the program never needs an if/else chain over the three options. This is
 * polymorphism inside an enum.
 */
public enum Visibility {

    /** Anyone can see the portfolio; following is instant (like a public Instagram account). */
    PUBLIC("Public", "Anyone can see your portfolio. People can follow you instantly.") {
        @Override
        public boolean canView(boolean isOwner, boolean isApprovedFollower) {
            return true;
        }

        @Override
        public boolean followNeedsApproval() {
            return false;
        }
    },

    /** Only followers you have approved can see it; follows arrive as requests. */
    PRIVATE("Private", "Only followers you approve can see your portfolio. Follows arrive as requests.") {
        @Override
        public boolean canView(boolean isOwner, boolean isApprovedFollower) {
            return isOwner || isApprovedFollower;
        }

        @Override
        public boolean followNeedsApproval() {
            return true;
        }
    },

    /** Nobody else can see it, not even followers, and you are hidden from Discover. */
    ONLY_ME("Only me", "Nobody else can see your portfolio, and you are hidden from Discover and the leaderboard.") {
        @Override
        public boolean canView(boolean isOwner, boolean isApprovedFollower) {
            return isOwner;
        }

        @Override
        public boolean followNeedsApproval() {
            return true;
        }
    };

    private final String label;
    private final String description;

    Visibility(String label, String description) {
        this.label = label;
        this.description = description;
    }

    /** May this viewer see the portfolio? */
    public abstract boolean canView(boolean isOwner, boolean isApprovedFollower);

    /** Does a new follow have to be accepted first? */
    public abstract boolean followNeedsApproval();

    public String getLabel() { return label; }
    public String getDescription() { return description; }

    /** Lenient parsing for values coming from the database or a form. Unknown -> PUBLIC. */
    public static Visibility parse(String value) {
        if (value == null) return PUBLIC;
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return PUBLIC;
        }
    }
}
