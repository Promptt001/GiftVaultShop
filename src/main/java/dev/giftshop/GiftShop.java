package dev.giftshop;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import org.slf4j.LoggerFactory;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class GiftShop implements ModInitializer {
    private static final AttachmentType<Wallet> WALLET = AttachmentRegistry.<Wallet>builder()
        .persistent(Wallet.CODEC).copyOnDeath().buildAndRegister(Identifier.parse("fabric_gift_shop:wallet"));
    private static GiftShop instance;
    private Settings settings;

    static GiftShop instance() { return instance; }

    static boolean editorAllowed(net.minecraft.server.MinecraftServer server, java.util.UUID owner) {
        if (!server.isSameThread() || !server.isRunning()) return false;
        var player = server.getPlayerList().getPlayer(owner);
        return player != null && allowed(player);
    }

    ConfigDraft openEditor(net.minecraft.server.MinecraftServer server, java.util.UUID owner) throws java.io.IOException {
        if (!editorAllowed(server, owner)) throw new IllegalStateException("Only the owner of a private world can edit settings.");
        var draft = ConfigDraft.open(Settings.path());
        Settings.parse(draft.root);
        return draft;
    }

    void saveEditor(net.minecraft.server.MinecraftServer server, java.util.UUID owner, ConfigDraft draft,
                    com.google.gson.JsonObject candidate) throws java.io.IOException {
        if (!editorAllowed(server, owner)) throw new IllegalStateException("Only the owner of a private world can save settings.");
        settings = draft.save(Settings.path(), candidate, root -> {
            var parsed = Settings.parse(root);
            for (String rule : live.giftRules().values()) {
                if (!parsed.gifts().containsKey(rule)) throw new IllegalArgumentException("TikTools still maps to gift rule: " + rule);
            }
            return parsed;
        });
    }
    private TikToolsConfig live = TikToolsConfig.OFF;
    private TikToolsFeed feed;
    private volatile boolean sharing;
    private String liveStatus = "off";
    private String lastStatus;
    private String lastGift;
    private final ViewerBoards boards = new ViewerBoards();
    private LikeScorePacket lastLikeScore;
    private final Alerts.Cooldown alertCooldown = new Alerts.Cooldown();
    private final Alerts.Cooldown likeCooldown = new Alerts.Cooldown();
    private final Alerts.Cooldown giftCooldown = new Alerts.Cooldown();

    @Override public void onInitialize() {
        instance = this;
        if (ShopMenu.TYPE == null) throw new IllegalStateException("Shop menu not registered");
        PayloadTypeRegistry.clientboundPlay().register(AlertBannerPacket.TYPE, AlertBannerPacket.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LikeScorePacket.TYPE, LikeScorePacket.CODEC);
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> {
            dispatcher.register(literal("giftshop").requires(GiftShop::allowed).executes(c -> {
                var p = c.getSource().getPlayerOrException();
                if (!ready(p)) return 0;
                p.openMenu(new SimpleMenuProvider((id, inventory, player) -> new ShopMenu(id, p, settings.offers(), settings.alerts().sounds()),
                    Component.literal("Gift Vault Shop")));
                return 1;
            }));
            dispatcher.register(literal("giftlive").requires(GiftShop::allowed).then(literal("status").executes(c -> {
                say(c.getSource().getPlayerOrException(), "TikTools: " + (feed == null ? liveStatus : live.mode() + " · " + feed.status()));
                if (feed != null && feed.likesSnapshot().total() >= 0)
                    say(c.getSource().getPlayerOrException(), "LIVE likes: " + feed.likesSnapshot().total());
                if (lastGift != null) say(c.getSource().getPlayerOrException(), lastGift);
                return 1;
            })));
            var resetBoard = literal("reset");
            for (boolean liveBoard : new boolean[]{true, false}) {
                var scope = literal(liveBoard ? "live" : "test");
                for (boolean gifts : new boolean[]{true, false}) scope.then(literal(gifts ? "gifts" : "likes").executes(c -> {
                    boards.reset(liveBoard, gifts, liveBoard && feed != null ? feed.lastSequence() : -1);
                    publishBoards();
                    say(c.getSource().getPlayerOrException(), "Cleared " + (liveBoard ? "live" : "test") + (gifts ? " gifts" : " likes") + " board only.");
                    return 1;
                }));
                resetBoard.then(scope);
            }
            dispatcher.register(literal("giftboard").requires(GiftShop::allowed).then(resetBoard));
            var sim = literal("giftsim").requires(GiftShop::allowed);
            sim.then(literal("balance").executes(c -> {
                say(c.getSource().getPlayerOrException(), "Balance: " + wallet(c.getSource().getPlayerOrException()).points() + " points");
                return 1;
            }));
            sim.then(literal("gift").then(argument("rule", StringArgumentType.string()).suggests((c, b) -> {
                if (settings != null) settings.gifts().keySet().stream().sorted().filter(s -> s.startsWith(b.getRemaining())).forEach(b::suggest);
                return b.buildFuture();
            }).then(argument("event_id", StringArgumentType.string()).then(argument("count", IntegerArgumentType.integer(1, 999))
                .then(argument("viewer", StringArgumentType.greedyString()).executes(c -> gift(c.getSource().getPlayerOrException(),
                    StringArgumentType.getString(c, "rule"), StringArgumentType.getString(c, "event_id"),
                    IntegerArgumentType.getInteger(c, "count"), StringArgumentType.getString(c, "viewer"))))))));
            sim.then(literal("comment").then(argument("viewer", StringArgumentType.string()).then(argument("message", StringArgumentType.greedyString()).executes(c ->
                activity(c.getSource().getPlayerOrException(), "comment", ViewerText.clean(StringArgumentType.getString(c, "viewer"), 48) + ": " + ViewerText.clean(StringArgumentType.getString(c, "message"), 220))))));
            sim.then(literal("like").then(argument("count", IntegerArgumentType.integer(1, 1_000_000))
                .then(argument("viewer", StringArgumentType.greedyString()).executes(c -> {
                    var p = c.getSource().getPlayerOrException();
                    if (!ready(p)) return 0;
                    int count = IntegerArgumentType.getInteger(c, "count");
                    String viewer = ViewerText.clean(StringArgumentType.getString(c, "viewer"), 48);
                    boards.simulation(false, viewer, count, 0);
                    publishBoards();
                    present(p, "like", viewer + " sent " + count + " likes", null, false, "", "", count);
                    return 1;
                }))));
            for (String kind : new String[]{"follow", "share", "join"}) {
                String action = switch (kind) { case "follow" -> " followed"; case "share" -> " shared the LIVE"; default -> " joined the LIVE"; };
                sim.then(literal(kind).then(argument("viewer", StringArgumentType.greedyString()).executes(c ->
                    activity(c.getSource().getPlayerOrException(), kind, ViewerText.clean(StringArgumentType.getString(c, "viewer"), 48) + action))));
            }
            dispatcher.register(sim);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try { settings = Settings.load(); }
            catch (Exception e) {
                settings = null;
                LoggerFactory.getLogger("Gift Vault Shop").error("Invalid gift-vault-shop.json; shop and simulator disabled until corrected", e);
            }
            if (settings == null || server.isDedicatedServer()) return;
            try {
                var path = FabricLoader.getInstance().getConfigDir().resolve("gift-vault-tiktools.json");
                live = TikToolsConfig.load(path, settings.gifts().keySet());
                liveStatus = live.mode() == TikToolsConfig.Mode.OFF ? "off" : "waiting for the local player";
            } catch (Exception ignored) {
                liveStatus = "invalid gift-vault-tiktools.json; check the setup guide and reopen";
                LoggerFactory.getLogger("Gift Vault Shop").warn("TikTools: {}", liveStatus);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tickLive);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stopLive());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            settings = null;
            live = TikToolsConfig.OFF;
            liveStatus = "off";
            lastStatus = null;
            lastGift = null;
            alertCooldown.reset();
            giftCooldown.reset();
            likeCooldown.reset();
            lastLikeScore = null;
            sharing = false;
            boards.clear();
            ViewerBoardView.current = ViewerBoardView.EMPTY;
        });
    }

    // Called before either vanilla owner removal/save or integrated shutdown teardown.
    public static void flushBeforeSave(MinecraftServer server, ServerPlayer owner) {
        var shop = instance;
        if (shop == null) return;
        shop.finishPrivateFeed(server, owner, false);
    }

    private void finishPrivateFeed(MinecraftServer server, ServerPlayer owner, boolean pauseForSharing) {
        if (feed == null || !server.isSameThread() || server.isDedicatedServer()) return;
        var profile = server.getSingleplayerProfile();
        if (owner != null && (profile == null || !profile.id().equals(owner.getUUID()))) return;
        if (owner == null && profile != null) owner = server.getPlayerList().getPlayer(profile.id());
        if (owner == null || !allowed(owner) || settings == null) {
            stopLive();
            return;
        }
        var closing = feed;
        var effects = new java.util.ArrayList<Settings.Rule>();
        var before = wallet(owner);
        Wallet after;
        if (pauseForSharing) {
            var batch = closing.pauseForSharing();
            after = LiveRewards.settle(batch.events(), before, live, settings.gifts(), effects::add);
            closing.credited(after);
            boards.settleSharing(batch, live.recipient());
            publishBoards();
        } else {
            feed = null;
            after = LiveRewards.finish(closing, before, live, settings.gifts(), effects::add);
        }
        if (after != before) wallet(owner, after);
        for (var rule : effects) applyEffect(owner, rule);
    }

    private void stopLive() {
        if (feed != null) { feed.close(); feed = null; }
        boards.endFeed();
    }

    public static void beginSharing(MinecraftServer server) {
        var shop = instance;
        if (shop == null) return;
        shop.sharing = true;
        server.executeBlocking(() -> {
            // Still private: seal intake and settle before binding without discarding
            // room/overflow state. The feed resumes only on a private tick.
            shop.finishPrivateFeed(server, null, true);
        });
    }

    public static void endSharingAttempt() {
        if (instance != null) instance.sharing = false;
    }

    private void disableSharedFeed(MinecraftServer server) {
        // Keep the world-session lockout even if the owner stops sharing later.
        // The pre-bind hook already settled admitted events; shared ticks never drain.
        if (feed != null) feed.pauseIngress();
        var profile = server.getSingleplayerProfile();
        if (profile != null) {
            var player = server.getPlayerList().getPlayer(profile.id());
            if (player != null) sendLikeScore(player, 0, -1);
        }
        liveStatus = "disabled in a shared world";
    }

    private void tickLive(MinecraftServer server) {
        if (live.mode() == TikToolsConfig.Mode.OFF) return;
        if (sharing) return; // The queued pre-bind task owns finalization.
        if (server.isDedicatedServer() || server.isPublished()) {
            disableSharedFeed(server);
            return;
        }
        var profile = server.getSingleplayerProfile();
        var owner = profile == null ? null : server.getPlayerList().getPlayer(profile.id());
        if (owner == null || !allowed(owner)) {
            stopLive(); publishBoards(); lastLikeScore = null; return;
        }
        if (feed == null) {
            try { feed = new TikToolsFeed(live.endpoint(System.getenv(TikToolsConfig.KEY_ENV)), live); }
            catch (IllegalArgumentException ignored) {
                live = TikToolsConfig.OFF;
                liveStatus = "set TIKTOOLS_API_KEY in the Minecraft process environment and reopen";
                say(owner, "TikTools: " + liveStatus);
                return;
            }
        }
        feed.credited(wallet(owner));
        feed.resumePrivate();
        feed.tick();
        var status = feed.status();
        // Don't send a chat line for each dropped activity message or each reconnect attempt.
        var headline = status.split(" · (?:like batches|activity messages) dropped:", 2)[0];
        if (!headline.equals(lastStatus)) {
            lastStatus = headline;
            if (headline.startsWith("LIVE room connected") || headline.contains("events may have been missed")
                || headline.contains("rejected")) say(owner, "TikTools: " + headline);
        }
        // Keep room confirmation and this tick's presentation in one order. A new
        // room can be confirmed either before this batch or after its packets, not between.
        synchronized (feed) {
            processLiveBatch(owner, feed.drainBatch());
            feed.credited(wallet(owner));
        }
    }

    private void processLiveBatch(ServerPlayer owner, TikToolsFeed.Batch batch) {
        var room = batch.room();
        boards.room(room.room(), room.start());
        sendLikeScore(owner, room.start(), settings.portrait().enabled() ? room.total() : -1);
        for (var event : batch.events()) {
            boolean delayed = !room.includes(event);
            if (!delayed) boards.live(event, live.recipient());
            if (event.gift() == null) {
                String detail = "";
                if (event.kind().equals("like")) {
                    var before = wallet(owner);
                    var after = LiveRewards.likes(before, live, event);
                    if (after != before) wallet(owner, after);
                    if (after.points() > before.points()) detail = "+" + (after.points() - before.points()) + " points";
                }
                if (!event.text().isEmpty()) present(owner, event.kind(), event.text() + (detail.isEmpty() ? "" : " — " + detail),
                    null, true, event.text(), detail, event.likes(), 0, delayed);
                continue;
            }
            var g = event.gift();
            lastGift = "Last finalized gift: ID " + (g.id().isEmpty() ? "missing" : g.id())
                + " · recipient " + (g.recipient().isEmpty() ? "missing" : g.recipient())
                + " · count " + (g.count() == 0 ? "invalid" : g.count())
                + " · transaction ID " + (g.transaction().isEmpty() ? "missing" : "present");
            String reason = g.refusal(live, false);
            if (reason.isEmpty()) {
                var reward = g.reward(live);
                var before = wallet(owner);
                if (before.hasLiveGift(reward)) {
                    lastGift += " · not credited: already processed";
                    continue;
                }
                if (gift(owner, reward.rule(), reward.key(), reward.count(), reward.viewer(), reward, g.soundDiamonds(), delayed) != 0) {
                    int delta = wallet(owner).points() - before.points();
                    lastGift += " · applied: " + (delta > 0 ? "+" : "") + delta + " points"
                        + (delta == 0 ? " (rule value or balance limit)" : "");
                    continue;
                }
                reason = "local gift rule unavailable";
            }
            lastGift += " · not credited: " + reason;
            present(owner, "gift", event.text(), null, true, event.text(), "", 0, g.soundDiamonds(), delayed);
        }
        publishBoards();
    }

    private void publishBoards() { ViewerBoardView.current = boards.snapshot(); }

    private void sendLikeScore(ServerPlayer player, long roomStart, long total) {
        var score = new LikeScorePacket(roomStart, total);
        if (!score.equals(lastLikeScore) && ServerPlayNetworking.canSend(player, LikeScorePacket.TYPE)) {
            ServerPlayNetworking.send(player, score);
            lastLikeScore = score;
        }
    }

    private static boolean allowed(CommandSourceStack source) { return source.getEntity() instanceof ServerPlayer p && allowed(p); }
    static boolean allowed(ServerPlayer p) {
        var server = p.level().getServer();
        var profile = server.getSingleplayerProfile();
        return !server.isDedicatedServer() && !server.isPublished() && profile != null && profile.id().equals(p.getUUID());
    }
    static Wallet wallet(ServerPlayer p) { return p.getAttachedOrElse(WALLET, Wallet.EMPTY); }
    static void wallet(ServerPlayer p, Wallet state) { p.setAttached(WALLET, state); }
    private boolean ready(ServerPlayer p) {
        if (settings != null) return true;
        say(p, "Invalid config/gift-vault-shop.json. Check the game log, fix it and reopen the world.");
        return false;
    }
    static void say(ServerPlayer p, String text) { p.sendSystemMessage(Component.literal("[Gift Vault] " + text)); }
    private int activity(ServerPlayer p, String kind, String text) {
        if (!ready(p)) return 0;
        present(p, kind, text, null, false);
        return 1;
    }
    private void present(ServerPlayer p, String kind, String text, Alerts.Cue override, boolean liveEvent) {
        present(p, kind, text, override, liveEvent, text, "", 0);
    }
    private void present(ServerPlayer p, String kind, String text, Alerts.Cue override, boolean liveEvent,
                         String bannerText, String detail, int likes) {
        present(p, kind, text, override, liveEvent, bannerText, detail, likes, 0, false);
    }
    private void present(ServerPlayer p, String kind, String text, Alerts.Cue override, boolean liveEvent,
                         String bannerText, String detail, int likes, long giftDiamonds, boolean delayed) {
        if (settings.chat().contains(kind)) {
            var color = switch (kind) {
                case "gift" -> net.minecraft.ChatFormatting.GOLD;
                case "follow", "share" -> net.minecraft.ChatFormatting.LIGHT_PURPLE;
                default -> net.minecraft.ChatFormatting.AQUA;
            };
            p.sendSystemMessage(Component.literal(delayed ? "[TikTok · Earlier room] " : liveEvent ? "[TikTok · LIVE] " : "[TikTok · Test] ").withStyle(color)
                .append(Component.literal(text).withStyle(net.minecraft.ChatFormatting.WHITE)));
        }
        var options = settings.alerts();
        var cue = override == null ? options.events().get(kind) : override;
        if (!delayed && cue != Alerts.Cue.OFF && (options.sounds() || options.particles())
            && (options.sounds() || cue != Alerts.Cue.PING)
            && (kind.equals("gift") ? giftCooldown : kind.equals("like") ? likeCooldown : alertCooldown).allow(p.level().getServer().getTickCount(),
                kind.equals("like") ? Math.max(60, options.cooldownTicks()) : options.cooldownTicks())) {
            cue.play(p, options, kind, giftDiamonds);
        }
        var portrait = settings.portrait();
        if (!delayed && portrait.shows(kind) && allowed(p) && ServerPlayNetworking.canSend(p, AlertBannerPacket.TYPE))
            ServerPlayNetworking.send(p, new AlertBannerPacket(kind, bannerText, detail, liveEvent, portrait.verticalPercent(), likes));
    }
    private int gift(ServerPlayer p, String key, String id, int count, String viewer) {
        return gift(p, key, id, count, viewer, null, 0, false);
    }
    private int gift(ServerPlayer p, String key, String id, int count, String viewer, TikToolsEvent.Reward reward, long giftDiamonds, boolean delayed) {
        boolean liveEvent = reward != null;
        if (!ready(p)) return 0;
        var rule = settings.gifts().get(key);
        if (rule == null) { say(p, "Unknown gift rule: " + key); return 0; }
        if (!liveEvent && id.toLowerCase(java.util.Locale.ROOT).startsWith(TikToolsEvent.LIVE_PREFIX)) {
            say(p, "That identifier prefix is reserved for TikTools.");
            return 0;
        }
        var before = wallet(p);
        Wallet after;
        try { after = liveEvent ? LiveRewards.gift(before, reward, rule) : before.gift(id, rule.points(), count); }
        catch (IllegalArgumentException e) { say(p, "Invalid gift event identifier (1–128 letters, digits, dots, underscores, colons or hyphens; starts with a letter or digit)."); return 0; }
        if (before == after) { if (!liveEvent) say(p, "Already processed: " + id); return 0; }
        wallet(p, after);
        if (!liveEvent) {
            boards.simulation(true, viewer, count, count); // Synthetic value: one diamond per simulated gift.
            publishBoards();
        }
        boolean applied = applyEffect(p, rule);
        int delta = after.points() - before.points();
        String sent = ViewerText.clean(viewer, liveEvent ? 100 : 48) + " sent " + count + " × " + key;
        String points = (delta > 0 ? "+" : "") + delta + " points";
        present(p, "gift", sent + " — " + points + (applied ? " · effect applied" : "") + ". Thanks!",
            rule.cue(), liveEvent, sent, points, 0, giftDiamonds, delayed);
        return 1;
    }
    private static boolean applyEffect(ServerPlayer player, Settings.Rule rule) {
        return rule.effect() != null && player.addEffect(new MobEffectInstance(rule.effect(), rule.seconds() * 20, rule.level() - 1));
    }
}
