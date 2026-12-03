package com.minix.model;

/**
 * The public-facing side of a user, edited on the Settings page. (Java record)
 *
 * @param showAmounts false = others see only percentages (weights, % profit), never rupee amounts
 */
public record UserProfile(long userId, String username, String displayName, String bio,
                          String avatarColor, Visibility visibility, boolean showAmounts,
                          long createdAt) {

    public static final String DEFAULT_COLOR = "#7c5cff";

    /** The name to show: the display name if set, otherwise the username. */
    public String shownName() {
        return displayName == null || displayName.isBlank() ? username : displayName;
    }
}
