package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Something the user should know about: an alert fired, someone followed them, a follow
 * request was accepted... Shown under the bell icon and as a pop-up. (Java record)
 */
public record Notification(long id, long userId, String type, String message, long time, boolean read)
        implements JsonSerializable {

    public static final String ALERT = "ALERT";
    public static final String FOLLOW_REQUEST = "FOLLOW_REQUEST";
    public static final String NEW_FOLLOWER = "NEW_FOLLOWER";
    public static final String FOLLOW_ACCEPTED = "FOLLOW_ACCEPTED";

    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("message", message);
        m.put("time", time);
        m.put("read", read);
        return m;
    }
}
