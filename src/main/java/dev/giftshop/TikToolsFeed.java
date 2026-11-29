package dev.giftshop;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

final class TikToolsFeed implements AutoCloseable {
    private static final int MAX_FRAME_CHARS = 65_536;
    private static final int MAX_GIFTS = 128, MAX_ACTIVITY = 256, MAX_LIKES = 256;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final URI endpoint;
    private final TikToolsConfig config;
    private final LongSupplier clock;
    private final ArrayDeque<TikToolsEvent> gifts = new ArrayDeque<>(), activity = new ArrayDeque<>(), likes = new ArrayDeque<>();
    private final HashSet<String> pendingGiftKeys = new HashSet<>();
    private Wallet credited = Wallet.EMPTY;
    private Attempt attempt;
    private boolean stopped, paused, rejected, gap;
    private long nextTry, retries, droppedActivity, droppedGifts, droppedLikes;
    private String room = "";
    private long roomLikes = -1, sequence, roomStart;
    private String state = "waiting to connect";

    TikToolsFeed(URI endpoint, TikToolsConfig config) { this(endpoint, config, () -> System.nanoTime() / 1_000_000); }
    TikToolsFeed(URI endpoint, TikToolsConfig config, LongSupplier clock) {
        this.endpoint = endpoint;
        this.config = config;
        this.clock = clock;
        nextTry = clock.getAsLong();
    }

    synchronized void tick() {
        if (stopped || paused || rejected) return;
        long now = clock.getAsLong();
        if (attempt == null) {
            if (now < nextTry) return;
            var a = new Attempt(now);
            attempt = a;
            state = "connecting";
            a.pending = client.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).buildAsync(endpoint, a);
            a.pending.whenComplete((ws, error) -> {
                if (error == null) return;
                Throwable cause = error.getCause() == null ? error : error.getCause();
                int status = cause instanceof WebSocketHandshakeException h ? h.getResponse().statusCode() : 0;
                failed(a, status == 401 || status == 403 ? "credentials or access rejected; reopen after fixing" : "connection failed",
                    status == 429 ? 60_000 : 0, status == 401 || status == 403);
            });
        } else if (now - attempt.lastSeen >= (attempt.roomReady ? 45_000 : 20_000)) {
            failed(attempt, "connection timed out", 0, false);
        } else if (attempt.socket != null && now - attempt.lastPing >= 15_000) {
            var a = attempt;
            a.lastPing = now;
            a.socket.sendPing(ByteBuffer.allocate(0)).exceptionally(error -> { failed(a, "heartbeat failed", 0, false); return null; });
        }
    }

    private synchronized void failed(Attempt a, String reason, long minimum, boolean terminal) {
        if (attempt != a || stopped) return;
        attempt = null;
        if (a.roomReady) gap = true;
        a.cancel();
        rejected = terminal;
        long delay = Math.max(minimum, Math.min(60_000, 1_000L << (int) Math.min(retries++, 6)));
        nextTry = clock.getAsLong() + delay;
        state = reason + (terminal ? "" : "; retrying in " + delay / 1_000 + "s");
    }

    synchronized String status() {
        return state + (gap ? " · events may have been missed" : "")
            + (droppedGifts > 0 ? " · gift queue overflow: new gifts refused until world reopen" : "")
            + (droppedLikes > 0 ? " · like batches dropped: " + droppedLikes : "")
            + (droppedActivity > 0 ? " · activity messages dropped: " + droppedActivity : "");
    }
    record LikesSnapshot(String room, long total, long start) {
        boolean includes(TikToolsEvent event) { return room.equals(event.room()) && event.sequence() > start; }
    }
    synchronized LikesSnapshot likesSnapshot() { return new LikesSnapshot(room, roomLikes, roomStart); }
    synchronized void credited(Wallet wallet) { credited = wallet; }
    synchronized long droppedGifts() { return droppedGifts; }
    synchronized long lastSequence() { return sequence; }
    record Batch(LikesSnapshot room, List<TikToolsEvent> events) {}
    synchronized Batch drainBatch() { return new Batch(likesSnapshot(), drain()); }
    synchronized List<TikToolsEvent> drain() {
        var events = new ArrayList<TikToolsEvent>();
        takeGifts(events, 16);
        take(likes, events, 4);
        take(activity, events, 4);
        return events;
    }
    private static void take(ArrayDeque<TikToolsEvent> queue, List<TikToolsEvent> out, int limit) {
        for (int i = 0; i < limit && !queue.isEmpty(); i++) out.add(queue.removeFirst());
    }
    private void takeGifts(List<TikToolsEvent> out, int limit) {
        for (int i = 0; i < limit && !gifts.isEmpty(); i++) {
            var gift = gifts.removeFirst();
            pendingGiftKeys.remove(gift.gift().reward(config).key());
            out.add(gift);
        }
    }
    // The same lock guards admission and sealing. Only the server thread drains.
    synchronized List<TikToolsEvent> finishRewards() {
        stopIngress();
        return remainingRewards();
    }
    synchronized Batch pauseForSharing() {
        pauseIngress();
        return new Batch(likesSnapshot(), remainingRewards());
    }
    synchronized void pauseIngress() {
        if (!paused && !stopped) {
            paused = true;
            var a = attempt;
            attempt = null;
            if (a != null) {
                gap |= a.roomReady;
                a.cancel();
            }
            if (!rejected) state = "paused for local sharing attempt";
        }
    }
    synchronized void resumePrivate() {
        if (!paused || stopped) return;
        paused = false;
        if (!rejected) state = "waiting to reconnect";
    }
    private List<TikToolsEvent> remainingRewards() {
        var events = new ArrayList<TikToolsEvent>(gifts.size() + likes.size());
        while (!gifts.isEmpty()) events.add(gifts.removeFirst());
        pendingGiftKeys.clear();
        take(likes, events, MAX_LIKES);
        activity.clear();
        return events;
    }
    @Override public synchronized void close() {
        stopIngress();
        gifts.clear();
        pendingGiftKeys.clear();
        likes.clear();
        activity.clear();
    }
    private void stopIngress() {
        if (stopped) return;
        stopped = true;
        var a = attempt;
        attempt = null;
        if (a != null) a.cancel();
        client.shutdownNow();
        state = "stopped";
    }

    private final class Attempt implements WebSocket.Listener {
        final StringBuilder frame = new StringBuilder();
        CompletableFuture<WebSocket> pending;
        WebSocket socket;
        long lastSeen, lastPing;
        boolean roomReady;
        Attempt(long now) { lastSeen = lastPing = now; }
        void cancel() {
            if (socket != null) socket.abort();
            if (pending != null) pending.cancel(true);
        }
        @Override public void onOpen(WebSocket ws) {
            synchronized (TikToolsFeed.this) {
                if (attempt != this || stopped) { ws.abort(); return; }
                socket = ws;
                state = "socket connected; waiting for LIVE room";
                ws.request(1);
            }
        }
        @Override public CompletableFuture<?> onText(WebSocket ws, CharSequence data, boolean last) {
            synchronized (TikToolsFeed.this) {
                if (attempt != this || stopped) return null;
                if (data.length() > MAX_FRAME_CHARS - frame.length()) {
                    failed(this, "message exceeded size limit", 0, false);
                    return null;
                }
                frame.append(data);
                if (last) {
                    var event = TikToolsEvent.parse(frame.toString());
                    frame.setLength(0);
                    if (event != null && event.kind().equals("roomInfo")) {
                        if (!room.equals(event.room())) { room = event.room(); roomLikes = -1; roomStart = ++sequence; }
                        roomReady = true;
                        retries = 0;
                        state = "LIVE room connected";
                    } else if (event != null && roomReady) {
                        var reward = event.gift() == null ? null : event.gift().reward(config);
                        if (event.kind().equals("like")) {
                            roomLikes = Math.max(roomLikes, event.totalLikes());
                            if (likes.size() == MAX_LIKES) { droppedLikes++; gap = true; }
                            else likes.addLast(event.inRoom(room).sequenced(++sequence));
                        } else if (reward != null) {
                            if (!credited.hasLiveGift(reward) && !pendingGiftKeys.contains(reward.key())) {
                                if (droppedGifts > 0 || gifts.size() == MAX_GIFTS) { droppedGifts++; gap = true; }
                                else {
                                    pendingGiftKeys.add(reward.key());
                                    gifts.addLast(event.inRoom(room).sequenced(++sequence));
                                }
                            }
                        } else if (event.gift() == null || event.gift().finalized()) {
                            if (activity.size() == MAX_ACTIVITY) { activity.removeFirst(); droppedActivity++; }
                            activity.addLast(event.inRoom(room).sequenced(++sequence));
                        }
                    }
                }
                // Before roomInfo, heartbeats must not extend the room-ready deadline.
                if (roomReady) lastSeen = clock.getAsLong();
                ws.request(1);
            }
            return null;
        }
        @Override public CompletableFuture<?> onPong(WebSocket ws, ByteBuffer message) {
            synchronized (TikToolsFeed.this) {
                if (attempt == this && !stopped) {
                    if (roomReady) lastSeen = clock.getAsLong();
                    ws.request(1);
                }
            }
            return null;
        }
        @Override public CompletableFuture<?> onClose(WebSocket ws, int code, String ignored) {
            failed(this, "connection closed (" + code + ")", code == 4404 || code == 4005 ? 60_000 : 0, code == 4401 || code == 4403);
            return null;
        }
        @Override public void onError(WebSocket ws, Throwable ignored) { failed(this, "connection interrupted", 0, false); }
    }
}
