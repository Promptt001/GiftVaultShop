package dev.giftshop;

final class ViewerBoardChecks {
    static void run() {
        var b = new ViewerBoards();
        var gift = gift("1", "Ada", "100", "20", "55", 2, 35, true);
        b.live(gift, "55");
        check(b.snapshot().liveGiftCounts().isEmpty(), "no confirmed room");
        b.room("9");
        b.live(gift, "55"); b.live(gift, "55");
        b.live(gift("1", "Ada", "101", "20", "55", 1, 20, true), "55");
        b.live(gift("2", "Bob", "100", "21", "55", 4, 1, true), "55");
        b.live(gift("3", "No Value", "100", "22", "55", 7, 0, true), "55");
        b.live(gift("4", "Wrong Recipient", "100", "23", "67", 1, 999, true), "55");
        b.live(gift("5", "Unfinished", "100", "24", "55", 1, 999, false), "55");
        b.live(gift("6", "No Transaction", "100", "", "55", 1, 999, true), "55");
        check(b.snapshot().liveGiftValues().size() == 2 && b.snapshot().liveGiftValues().getFirst().value() == 90,
            "final value, duplicate and sibling transaction, recipient, missing value/ID");
        check(b.snapshot().liveGiftCounts().getFirst().name().equals("No Value"), "quantity ranks separately");
        var firstLike = like("1", "Old", "1000", 9);
        b.live(firstLike, "55"); b.live(firstLike, "55");
        b.live(like("1", "Renamed", "1001", 4), "55");
        b.live(like("2", "Renamed", "1002", 5), "55");
        b.live(like("", "Unidentified", "1003", 100), "55");
        b.simulation(false, "Tester", 500, 0);
        b.simulation(true, "Tester", 1, 1);
        var snapshot = b.snapshot();
        check(snapshot.liveLikes().size() == 2 && snapshot.liveLikes().getFirst().count() == 13
            && snapshot.liveLikes().getFirst().name().equals("Renamed") && snapshot.testLikes().getFirst().count() == 500,
            "stable viewer IDs, latest display name, separate test data and like dedup");
        b.reset(true, false, 20); b.live(firstLike.sequenced(21), "55");
        var queued = like("2", "Queued Before Reset", "1004", 800);
        b.live(queued.sequenced(20), "55"); b.live(queued.sequenced(21), "55");
        check(b.snapshot().liveLikes().isEmpty() && b.snapshot().liveGiftCounts().equals(snapshot.liveGiftCounts())
            && b.snapshot().testLikes().equals(snapshot.testLikes()) && snapshot.liveLikes().size() == 2,
            "one board resets, snapshots stay immutable and replays stay blocked");
        var noId = like("2", "Bob", "", 6).sequenced(22);
        b.live(noId, "55"); b.live(noId, "55");
        var neither = new TikToolsEvent("like", "", null, 500, -1, "9", "2", "Bob", "", 23);
        b.live(neither, "55");
        check(b.snapshot().liveLikes().getFirst().count() == 6, "missing message ID uses room-total key; neither is excluded");
        b.room("9"); b.live(gift, "55");
        check(b.snapshot().liveGiftValues().equals(snapshot.liveGiftValues()), "same room reconnect keeps board and replay state");
        b.room("10"); b.live(gift, "55");
        check(b.snapshot().liveGiftCounts().isEmpty() && !b.snapshot().testGiftCounts().isEmpty(), "new room rejects old events");
        b.clear();
        for (int i = 0; i < 15; i++) b.simulation(false, "Tester " + i, i + 1, 0);
        check(b.snapshot().testLikes().size() == 10 && b.snapshot().testLikes().getFirst().count() == 15
            && b.snapshot().testGiftCounts().isEmpty(), "top ten capped and world state cleared");
        System.out.println("PASS: viewer boards, gift valuation, identity, dedup, room, resets and simulator isolation");
    }

    private static TikToolsEvent like(String id, String name, String msg, int count) {
        return TikToolsEvent.parse("""
            {"event":"like","data":{"user":{"userId":"%s","nickname":"%s"},"msgId":"%s","likeCount":%d,"totalLikes":999}}
            """.formatted(id, name, msg, count)).inRoom("9");
    }

    private static TikToolsEvent gift(String id, String name, String gift, String tx, String recipient, int count, int value, boolean end) {
        return TikToolsEvent.parse("""
            {"event":"gift","data":{"user":{"userId":"%s","nickname":"%s"},"giftId":"%s","transactionId":"%s",
            "receiverUserId":"%s","repeatCount":%d,"diamondCount":%d,"repeatEnd":%b}}
            """.formatted(id, name, gift, tx, recipient, count, value, end)).inRoom("9");
    }

    private static void check(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }
}
