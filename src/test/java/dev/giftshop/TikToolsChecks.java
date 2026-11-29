package dev.giftshop;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

final class TikToolsChecks {
    private static final String RECIPIENT = "6776000000000000010";
    private static final String TX = "7789000000000000031";
    private static final String ROOM = "{\"event\":\"roomInfo\",\"roomId\":\"7789000000000000010\"}";
    private static final String GIFT = """
        {"event":"gift","data":{"giftId":5655,"giftName":"Rose","user":{"uniqueId":"tester"},
        "receiverUserId":"%s","transactionId":%s,"repeatEnd":true,"repeatCount":3}}
        """.formatted(RECIPIENT, TX);

    private static final String SINGLE = GIFT.replace("\"repeatEnd\":true", "\"giftType\":2,\"combo\":false");
    private static final String SIBLING = SINGLE.replace("5655", "5656").replace("\"repeatCount\":3", "\"repeatCount\":2");

    static void run() throws Exception {
        var rewardMode = configFiles();
        require(config("rewards").equals(rewardMode), "explicit rewards and default rewards are equivalent");
        var readOnly = config("read_only");
        var gift = TikToolsEvent.parse(GIFT).gift();
        require(gift.transaction().equals(TX), "64-bit transaction ID must not go through floating point");
        var reward = gift.reward(rewardMode);
        require(gift.soundDiamonds() == 0, "missing gift value keeps the default sound");
        for (String invalid : List.of("-1", "1.5", "\"10\"", "999999999999")) {
            var malformedValue = TikToolsEvent.parse(GIFT.replace("\"repeatCount\"", "\"diamondCount\":" + invalid + ",\"repeatCount\"")).gift();
            require(malformedValue.soundDiamonds() == 0 && reward.equals(malformedValue.reward(rewardMode)),
                "invalid sound valuation does not change rewards");
        }
        var valued = GIFT.replace("\"repeatCount\"", "\"diamondCount\":35,\"repeatCount\"");
        require(TikToolsEvent.parse(valued).gift().soundDiamonds() == 105
            && TikToolsEvent.parse(valued.replace("true", "false")).gift().soundDiamonds() == 0,
            "full finalized combo drives sound valuation");
        require(Alerts.giftSoundTier(0) == 0 && Alerts.giftSoundTier(1) == 1 && Alerts.giftSoundTier(9) == 1
            && Alerts.giftSoundTier(10) == 2 && Alerts.giftSoundTier(99) == 2 && Alerts.giftSoundTier(100) == 3,
            "gift sound tier boundaries");
        require(gift.reward(readOnly) == null, "read-only cannot request rewards");
        require(reward.rule().equals("rose") && reward.count() == 3, "reward requires mapped ID and uses final count");
        require(TikToolsEvent.parse(GIFT.replace(TX, '"' + TX + '"')).gift().reward(rewardMode).key().equals(reward.key()), "numeric and text ID match");
        for (String bad : List.of(GIFT.replace("true", "false"), GIFT.replace("true", "\"true\""),
            GIFT.replace("\"transactionId\":" + TX + ",", ""), GIFT.replace(RECIPIENT, "999"),
            GIFT.replace(RECIPIENT, ""), GIFT.replace("5655", "5656"), GIFT.replace(":3}", ":1000}"), GIFT.replace(":3}", ":3.5}"))) {
            require(TikToolsEvent.parse(bad).gift().reward(rewardMode) == null, "unsafe gift must not request a reward");
        }
        require(TikToolsEvent.parse("nope") == null && TikToolsEvent.parse("{\"event\":\"roomInfo\"}") == null, "malformed input");
        for (var pair : Map.of("chat", "comment", "follow", "follow", "share", "share", "member", "join", "like", "like").entrySet()) {
            var event = TikToolsEvent.parse("{\"event\":\"" + pair.getKey() + "\",\"data\":{\"comment\":\"/op someone\",\"likeCount\":4}}");
            require(event.kind().equals(pair.getValue()) && event.gift() == null, "activity routing is display-only");
        }
        require(rewardMode.endpoint("a&b").toString().equals("wss://api.tik.tools?uniqueId=tester&apiKey=a%26b"), "fixed endpoint and URL encoding");
        require(TikToolsConfig.parse(JsonParser.parseString("{\"mode\":\"off\"}").getAsJsonObject(), Set.of()).mode() == TikToolsConfig.Mode.OFF, "off needs no key or username");
        for (String unconfirmed : List.of(SINGLE.replace("giftType\":2", "giftType\":1"),
                SINGLE.replace("combo\":false", "combo\":true"), SINGLE.replace("giftType\":2", "giftType\":\"2\""))) {
            require(TikToolsEvent.parse(unconfirmed).gift().reward(rewardMode) == null,
                "unfinished, conflicting or malformed completion cannot credit");
        }
        var type4 = SINGLE.replace("\"giftType\":2", "\"giftType\":4,\"repeatEnd\":false");
        require(TikToolsEvent.parse(type4).gift().reward(rewardMode) != null, "complete non-streak frame with repeatEnd false");
        require(TikToolsEvent.parse(SINGLE).gift().reward(readOnly) == null, "single-frame gifts cannot bypass read-only");
        require(TikToolsEvent.parse(SINGLE.replace(RECIPIENT, "1234")).gift().reward(rewardMode) == null,
            "single-frame gifts to other recipients cannot credit");
        streamRewards(rewardMode, readOnly);
        loopback(rewardMode);
        System.out.println("PASS: TikTools event routing, reward refusals, reconnect, duplicate and wallet reload over loopback WebSocket");
    }

    private static TikToolsConfig configFiles() throws Exception {
        var scratch = Files.createDirectories(Path.of(System.getProperty("giftshop.testScratch")));
        var dir = Files.createTempDirectory(scratch, "tiktools-default-");
        var file = dir.resolve("gift-vault-tiktools.json");
        var rules = Set.of("rose");
        try {
            require(TikToolsConfig.load(file, rules).mode() == TikToolsConfig.Mode.OFF, "no file stays off");
            String configured = """
                {"username":"@tester","recipientUserId":"%s","giftRules":{"5655":"rose"}}
                """.formatted(RECIPIENT);
            var gift = TikToolsEvent.parse(GIFT).gift();
            for (String mode : List.of("read_only", "off")) {
                String explicit = configured.replace("{\"username", "{\"mode\":\"" + mode + "\",\"username");
                Files.writeString(file, explicit);
                var loaded = TikToolsConfig.load(file, rules);
                require(loaded.mode().name().equalsIgnoreCase(mode) && gift.reward(loaded) == null,
                    "explicit " + mode + " must never award points even with complete reward fields");
                require(Files.readString(file).equals(explicit), "loading must not rewrite " + mode);
            }
            Files.writeString(file, configured);
            var defaults = TikToolsConfig.load(file, rules);
            require(defaults.mode() == TikToolsConfig.Mode.REWARDS && gift.reward(defaults) != null,
                "complete configuration without mode defaults to rewards");
            require(Files.readString(file).equals(configured), "loading must not rewrite the config");
            for (String invalid : List.of("{}", "{\"username\":\"tester\"}", configured.replace(RECIPIENT, ""),
                configured.replace("rose", "unknown"), configured.replace("{\"5655\":\"rose\"}", "{}"),
                configured.replace("{\"username", "{\"mode\":null,\"username"),
                configured.replace("{\"username", "{\"mode\":\"\",\"username"),
                configured.replace("{\"username", "{\"mode\":\"typo\",\"username"))) {
                Files.writeString(file, invalid);
                try {
                    TikToolsConfig.load(file, rules);
                    throw new AssertionError("invalid configuration must fail closed");
                } catch (IllegalArgumentException expected) { /* rejected */ }
            }
            return defaults;
        } finally {
            Files.deleteIfExists(file);
            Files.delete(dir);
        }
    }

    private static TikToolsConfig config(String mode) {
        return TikToolsConfig.parse(JsonParser.parseString("""
            {"mode":"%s","username":"@tester","recipientUserId":"%s","giftRules":{"5655":"rose"}}
            """.formatted(mode, RECIPIENT)).getAsJsonObject(), Set.of("rose"));
    }

    private static void streamRewards(TikToolsConfig rewards, TikToolsConfig readOnly) {
        var legacy = Wallet.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("""
            {"points":20,"gifts":["demo:old"]}
            """)).getOrThrow();
        require(legacy.points() == 20 && legacy.gifts().contains("demo:old") && legacy.likeTotals().isEmpty(), "old wallets load intact");
        String room = "998877";
        var initial = legacy.liveLikes(rewards, room, 100, 4, false);
        require(initial.points() == 20, "first batch establishes baseline only");
        var credited = initial.liveLikes(rewards, room, 104, 4, false);
        require(credited.points() == 24, "one point per new like");
        require(credited.liveLikes(rewards, room, 103, 3, false) == credited, "older likes do not count");
        require(credited.liveLikes(readOnly, room, 200, 8, false) == credited, "read-only does not change balance or baseline");
        require(credited.liveLikes(rewards, room, 200, 8, true) == credited, "paused rewards cannot count likes");
        require(credited.liveLikes(rewards, room, -1, 8, false) == credited, "no total, no credit");
        require(credited.liveLikes(rewards, "", 200, 8, false) == credited, "no room, no credit");
        require(credited.liveLikes(rewards, room, 200, 0, false) == credited, "invalid batch cannot pay points");
        var afterGift = credited.gift("demo:new", 5, 2).spend(1);
        var saved = Wallet.CODEC.encodeStart(JsonOps.INSTANCE, afterGift).getOrThrow();
        var reopened = Wallet.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        require(reopened.equals(afterGift) && reopened.liveLikes(rewards, room, 104, 4, false) == reopened,
            "reloading and purchasing retain the replay guard");
        var otherRoom = reopened.liveLikes(rewards, "998878", 7, 3, false);
        require(otherRoom.points() == 33 && otherRoom.liveLikes(rewards, "998878", 9, 2, false).points() == 35,
            "a new room begins a separate baseline");
        require(reopened.liveLikes(rewards, room, 999, 4, false).points() == 37, "no payout for missed like batches");
        require(reopened.liveLikes(rewards, room, 106, 4, false).points() == 35, "only new likes in an overlapping count are credited");
        require(TikToolsEvent.liveGiftPoints(5) == 50 && TikToolsEvent.liveGiftPoints(-3) == -3
            && TikToolsEvent.liveGiftPoints(Wallet.LIMIT) == Wallet.LIMIT, "positive live gift valuation and bounds");
        var g = TikToolsEvent.parse(GIFT).gift();
        require(g.refusal(readOnly, false).startsWith("read-only") && g.refusal(rewards, true).startsWith("rewards paused"), "mode and backlog diagnostics");
        require(TikToolsEvent.parse(GIFT.replace("5655", "9999")).gift().refusal(rewards, false).equals("unmapped gift ID 9999"), "unmapped gift diagnostic");
        require(TikToolsEvent.parse(GIFT.replace(TX, "null")).gift().refusal(rewards, false).contains("transaction ID"), "missing transaction diagnostic");
        require(TikToolsEvent.parse("""
            {"event":"member","data":{"user":{"nickname":"Screen Name","uniqueId":"handle"}}}
            """).text().equals("Screen Name / @handle joined the LIVE"), "screen name and handle appear together");
        require(TikToolsEvent.parse("""
            {"event":"member","data":{"user":{"nickname":"Screen Name"}}}
            """).text().equals("Screen Name joined the LIVE"), "nickname fallback");
    }

    private static void loopback(TikToolsConfig config) throws Exception {
        var multi = TikToolsConfig.parse(JsonParser.parseString("""
            {"username":"tester","recipientUserId":"%s","giftRules":{"5655":"rose","5656":"rose"}}
            """.formatted(RECIPIENT)).getAsJsonObject(), Set.of("rose"));
        var clock = new AtomicLong();
        try (var listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
             var feed = new TikToolsFeed(URI.create("ws://127.0.0.1:" + listener.getLocalPort()), clock::get);
             var executor = Executors.newSingleThreadExecutor()) {
            listener.setSoTimeout(4_000);
            var provider = executor.submit(() -> {
                try (var first = accept(listener)) {
                    send(first, 0x81, GIFT); // ignored before room confirmation
                    send(first, 0x81, ROOM);
                    send(first, 0x81, SINGLE.replace(TX, "7789000000000000032"));
                    send(first, 0x81, SIBLING.replace(TX, "7789000000000000032"));
                    send(first, 0x81, SINGLE.replace("combo\":false", "combo\":true"));
                    send(first, 0x81, GIFT.replace("true", "false"));
                    send(first, 0x01, GIFT.substring(0, 60)); // fragmented delivery
                    send(first, 0x80, GIFT.substring(60));
                    send(first, 0x81, "{\"event\":\"like\",\"data\":{\"likeCount\":5,\"totalLikes\":500}}");
                    send(first, 0x81, "{\"event\":\"like\",\"data\":{\"likeCount\":3,\"totalLikes\":503}}");
                    send(first, 0x88, new byte[]{3, (byte) 232});
                }
                try (var second = accept(listener)) {
                    send(second, 0x81, ROOM);
                    send(second, 0x81, GIFT);
                    for (int i = 0; i < 260; i++) send(second, 0x81, "{\"event\":\"like\",\"data\":{\"likeCount\":1}}");
                    for (int i = 0; i < 129; i++) send(second, 0x81, GIFT);
                    second.setSoTimeout(4_000);
                    require(second.getInputStream().read() == -1, "closing the feed closes the wire");
                }
                return null;
            });
            feed.tick();
            await(() -> feed.status().contains("may have been missed"));
            var first = feed.drain();
            require(first.size() == 5 && first.subList(0, 3).stream().allMatch(e -> e.gift() != null && e.gift().finalized()),
                "two complete single-frame gifts and one closing streak reach the drain; unfinished and pre-room gifts do not");
            require(feed.likesSnapshot().total() == 503, "scoreboard reads the room total, not the individual like batch");
            var liked = Wallet.EMPTY;
            for (var event : first.subList(3, 5))
                liked = liked.liveLikes(config, event.room(), event.totalLikes(), event.likes(), false);
            require(liked.points() == 3, "likes reach wallet with the confirmed room via the socket");
            var w = liked;
            for (var event : first.subList(0, 3)) {
                var grant = event.gift().reward(multi);
                w = w.liveGift(grant, 5);
                require(w.liveGift(grant, 5) == w, "immediate exact replay cannot credit twice");
            }
            require(w.points() == 403, "distinct gift IDs on one transaction and the closing streak all credit once");
            var saved = Wallet.CODEC.encodeStart(JsonOps.INSTANCE, w).getOrThrow();
            var reopened = Wallet.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
            for (var event : first.subList(0, 3))
                require(reopened.liveGift(event.gift().reward(multi), 5) == reopened, "all new gift keys survive a wallet reload");
            var primary = TikToolsEvent.parse(SINGLE).gift().reward(multi);
            var sibling = TikToolsEvent.parse(SIBLING).gift().reward(multi);
            var legacyKey = "tiktools:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((RECIPIENT + ":" + TX).getBytes(StandardCharsets.UTF_8)));
            var legacy = Wallet.CODEC.parse(JsonOps.INSTANCE,
                JsonParser.parseString("{\"points\":150,\"gifts\":[\"" + legacyKey + "\"]}")).getOrThrow();
            require(legacy.liveGift(primary, 5) == legacy && legacy.liveGift(sibling, 5) == legacy,
                "legacy wallet cannot distinguish sibling gift IDs; neither can credit on replay");
            clock.addAndGet(1_000);
            feed.tick();
            await(feed::rewardsPaused);
            var b = feed.drain().getFirst().gift().reward(config);
            require(reopened.liveGift(b, -5) == reopened, "replayed gift cannot change the saved balance");
            require(feed.status().contains("activity messages dropped: 4") && feed.status().contains("overflow"), "bounded queues and visible loss");
            feed.close();
            require(feed.drain().isEmpty(), "stop discards queued events");
            provider.get(5, TimeUnit.SECONDS);
        }
    }

    private static Socket accept(ServerSocket server) throws Exception {
        var socket = server.accept();
        socket.setSoTimeout(4_000);
        try {
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String line, key = null;
            while ((line = input.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-key:")) key = line.substring(line.indexOf(':') + 1).trim();
            }
            require(key != null, "client sent a WebSocket handshake");
            var hash = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            var response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                + Base64.getEncoder().encodeToString(hash) + "\r\n\r\n";
            socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
            return socket;
        } catch (Exception | AssertionError e) { socket.close(); throw e; }
    }
    private static void send(Socket socket, int opcode, String text) throws IOException { send(socket, opcode, text.getBytes(StandardCharsets.UTF_8)); }
    private static void send(Socket socket, int opcode, byte[] bytes) throws IOException {
        var data = new DataOutputStream(socket.getOutputStream());
        data.writeByte(opcode);
        if (bytes.length < 126) data.writeByte(bytes.length);
        else { data.writeByte(126); data.writeShort(bytes.length); }
        data.write(bytes);
    }
    private static void await(BooleanSupplier condition) throws InterruptedException {
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(5);
        require(condition.getAsBoolean(), "timed out waiting for WebSocket state");
    }
    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
