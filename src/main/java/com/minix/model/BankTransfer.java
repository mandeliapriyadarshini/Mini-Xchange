package com.minix.model;

import com.minix.util.JsonSerializable;

import java.util.LinkedHashMap;
import java.util.Map;

/** One move of play money between the pretend bank and trading cash. (Java record) */
public record BankTransfer(long id, long userId, TransferType type, double amount, String bankName, long time)
        implements JsonSerializable {

    @Override
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("amount", amount);
        m.put("bankName", bankName);
        m.put("time", time);
        return m;
    }
}
