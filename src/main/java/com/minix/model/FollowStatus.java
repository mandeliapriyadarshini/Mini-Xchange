package com.minix.model;

/** State of a follow between two users. */
public enum FollowStatus {
    /** Sent to a private account and waiting for them to accept. */
    PENDING,
    /** Accepted (or instant, for public accounts). */
    ACCEPTED
}
