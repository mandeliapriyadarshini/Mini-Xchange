package com.minix.data;

import com.minix.model.FollowStatus;

/** One row of the "follows" table: follower -> followee. (Java record) */
public record FollowRecord(long followerId, String followerName, long followeeId, String followeeName,
                           FollowStatus status, long time) { }
