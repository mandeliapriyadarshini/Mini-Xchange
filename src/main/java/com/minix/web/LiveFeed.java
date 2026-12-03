package com.minix.web;

import com.minix.engine.MatchingEngine;
import com.minix.engine.TradeListener;
import com.minix.exceptions.InvalidOrderException;
import com.minix.model.Trade;
import com.minix.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * LIVE UPDATES with Server-Sent Events (SSE).
 *
 * Each browser opens ONE long-lived connection to /api/stream?symbol=BYTE and keeps it open.
 * Twice a second a background thread sends every browser the latest prices of all stocks,
 * the new trades, and the order book of the ONE stock that browser is looking at (sending
 * all 55 order books to everyone would be wasteful). In JavaScript this is received with
 * `new EventSource(...)`; when the user picks another stock the page simply reconnects.
 *
 * LiveFeed is also a TradeListener: the engine hands it every trade, and it queues
 * them up until the next broadcast.
 */
public class LiveFeed implements HttpHandler, TradeListener {

    private static final int BOOK_DEPTH = 12;

    private final MatchingEngine engine;
    private final List<Client> clients = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedQueue<Trade> pendingTrades = new ConcurrentLinkedQueue<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "live-feed");
        t.setDaemon(true);
        return t;
    });

    /** One connected browser. The latch keeps its HTTP request open until it disconnects. */
    private static class Client {
        final OutputStream out;
        final String symbol;   // whose order book this browser wants (may be null)
        final CountDownLatch closed = new CountDownLatch(1);
        Client(OutputStream out, String symbol) { this.out = out; this.symbol = symbol; }
    }

    public LiveFeed(MatchingEngine engine) {
        this.engine = engine;
    }

    public void start() {
        scheduler.scheduleAtFixedRate(this::broadcast, 500, 500, TimeUnit.MILLISECONDS);
    }

    @Override
    public void onTrade(Trade trade) {
        pendingTrades.add(trade);   // called inside the engine: just queue it, do no slow work here
    }

    /** A browser connects: send headers, then wait here until it goes away. */
    @Override
    public void handle(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, 0);   // 0 = response length unknown, keep streaming
        String symbol = HttpUtil.parseParams(ex.getRequestURI().getRawQuery()).get("symbol");
        Client client = new Client(ex.getResponseBody(), symbol == null ? null : symbol.toUpperCase());
        clients.add(client);
        try {
            // full picture straight away
            sendTo(client, buildMessages(engine.getRecentTrades(), List.of(client)).get(client.symbol));
            client.closed.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            clients.remove(client);
            ex.close();
        }
    }

    private void broadcast() {
        try {
            if (clients.isEmpty()) {
                pendingTrades.clear();
                return;
            }
            List<Trade> newTrades = new ArrayList<>();
            Trade t;
            while ((t = pendingTrades.poll()) != null) newTrades.add(0, t);   // newest first
            Map<String, String> messages = buildMessages(newTrades, clients);   // one per symbol
            for (Client c : clients) sendTo(c, messages.get(c.symbol));
        } catch (RuntimeException e) {
            System.err.println("Live feed error: " + e.getMessage());   // keep the scheduler alive
        }
    }

    /**
     * Builds the JSON text once per different symbol the clients are watching
     * (ten browsers on BYTE share one message). Key null = no order book wanted.
     */
    private Map<String, String> buildMessages(List<Trade> trades, List<Client> forClients) {
        // hold the engine's lock while reading, so prices and books form one consistent picture
        synchronized (engine) {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("stocks", engine.getStocks());
            msg.put("trades", trades);
            msg.put("time", System.currentTimeMillis());

            Map<String, String> bySymbol = new HashMap<>();
            for (Client c : forClients) {
                if (bySymbol.containsKey(c.symbol)) continue;
                Object book = null;
                if (c.symbol != null) {
                    try {
                        book = engine.getOrderBookSnapshot(c.symbol, BOOK_DEPTH);
                    } catch (InvalidOrderException ignored) {
                        // unknown symbol in the URL: just send no book
                    }
                }
                msg.put("book", book);
                bySymbol.put(c.symbol, Json.stringify(msg));
            }
            return bySymbol;
        }
    }

    private void sendTo(Client c, String json) {
        if (json == null) return;
        try {
            // SSE format: "data: <text>" followed by an empty line
            c.out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
            c.out.flush();
        } catch (IOException e) {
            c.closed.countDown();   // browser closed the tab: release its request thread
        }
    }

    public int clientCount() {
        return clients.size();
    }
}
