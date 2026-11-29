package dev.giftshop;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Owned by the integrated server thread. Only immutable display rows leave this class. */
final class ViewerBoards {
    private static final int MAX_VIEWERS = 16_384, MAX_EVENTS = 262_144;
    private static final int MAX_ROWS = 10;
    private final Board liveLikes = new Board(), liveGifts = new Board(), testLikes = new Board(), testGifts = new Board();
    private String room = "";
    private long roomStart;
    private boolean dirty = true;
    private ViewerBoardView.Snapshot published = ViewerBoardView.EMPTY;

    void room(String next) { room(next, 0); }

    void room(String next, long start) {
        if (room.equals(next) && roomStart == start) return;
        room = next;
        roomStart = start;
        liveLikes.clearRoom(); liveGifts.clearRoom(); dirty = true;
    }

    void settleSharing(TikToolsFeed.Batch batch, String recipient) {
        var current = batch.room();
        room(current.room(), current.start());
        for (var event : batch.events()) if (current.includes(event)) live(event, recipient);
    }

    void endFeed() {
        room("", 0);
        liveLikes.cutoff = liveGifts.cutoff = -1;
    }

    void live(TikToolsEvent e, String recipient) {
        if (room.isEmpty() || !room.equals(e.room()) || e.viewerKey().isEmpty()) return;
        var g = e.gift();
        if (g != null) {
            if (!g.finalized() || g.count() <= 0 || g.id().isEmpty() || g.transaction().isEmpty()
                || g.recipient().isEmpty() || (!recipient.isEmpty() && !recipient.equals(g.recipient()))) return;
            dirty |= liveGifts.add(e.viewerKey(), e.displayName(), g.count(), g.soundDiamonds(),
                g.recipient() + ":" + g.id() + ":" + g.transaction(), e.sequence());
        } else if (e.kind().equals("like") && e.likes() > 0) {
            String key = e.messageId().isEmpty() ? (e.totalLikes() < 0 ? "" : "total:" + e.viewerKey() + ":" + e.totalLikes())
                : "msg:" + e.messageId();
            if (!key.isEmpty()) dirty |= liveLikes.add(e.viewerKey(), e.displayName(), e.likes(), 0, key, e.sequence());
        }
    }

    void simulation(boolean gifts, String viewer, int count, long value) {
        String name = ViewerText.clean(viewer, 48);
        if (!name.isBlank()) dirty |= (gifts ? testGifts : testLikes)
            .add(name.toLowerCase(Locale.ROOT), name, count, value, "", 0);
    }

    void reset(boolean live, boolean gifts, long cutoff) {
        var board = live ? (gifts ? liveGifts : liveLikes) : (gifts ? testGifts : testLikes);
        board.rows.clear();
        board.cutoff = cutoff;
        // A display reset does not make an already seen event new again.
        dirty = true;
    }

    void clear() {
        endFeed(); testLikes.clearRoom(); testGifts.clearRoom(); dirty = true;
    }

    ViewerBoardView.Snapshot snapshot() {
        if (dirty) {
            published = new ViewerBoardView.Snapshot(liveLikes.top(false), liveGifts.top(false), liveGifts.top(true),
                testLikes.top(false), testGifts.top(false), testGifts.top(true));
            dirty = false;
        }
        return published;
    }

    private static final class Board {
        final HashMap<String, ViewerBoardView.Row> rows = new HashMap<>();
        final LinkedHashSet<String> seen = new LinkedHashSet<>();
        long cutoff = -1;
        void clearRoom() { rows.clear(); seen.clear(); }
        boolean add(String key, String name, int count, long value, String eventId, long sequence) {
            var old = rows.get(key);
            if (old == null && rows.size() >= MAX_VIEWERS) return false;
            if (!eventId.isEmpty()) {
                if (!seen.add(eventId)) return false;
                if (seen.size() > MAX_EVENTS) seen.removeFirst();
            }
            if (sequence <= cutoff) return false;
            rows.put(key, new ViewerBoardView.Row(name, sum(old == null ? 0 : old.count(), count),
                sum(old == null ? 0 : old.value(), value)));
            return true;
        }
        List<ViewerBoardView.Row> top(boolean byValue) {
            var order = Comparator.<ViewerBoardView.Row>comparingLong(r -> byValue ? r.value() : r.count()).reversed()
                .thenComparing(ViewerBoardView.Row::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(ViewerBoardView.Row::name);
            return rows.entrySet().stream().filter(e -> !byValue || e.getValue().value() > 0)
                .sorted(java.util.Map.Entry.<String, ViewerBoardView.Row>comparingByValue(order)
                    .thenComparing(java.util.Map.Entry::getKey))
                .limit(MAX_ROWS).map(java.util.Map.Entry::getValue).toList();
        }
        private static long sum(long a, long b) { return a + Math.min(Long.MAX_VALUE - a, b); }
    }
}
