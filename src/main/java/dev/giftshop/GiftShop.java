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
    private String liveStatus = "off";
    private String lastStatus;
    private String lastGift;
    private long lastLikeScore = -1;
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
            lastLikeScore = -1;
        });
    }

    private void stopLive() {
        if (feed != null) { feed.close(); feed = null; }
    }

    private void tickLive(MinecraftServer server) {
        if (live.mode() == TikToolsConfig.Mode.OFF) return;
        if (server.isDedicatedServer() || server.isPublished()) {
            stopLive();
            // Clear any previously visible counter when this world is opened to the network.
            var profile = server.getSingleplayerProfile();
            if (profile != null) {
                var player = server.getPlayerList().getPlayer(profile.id());
                if (player != null) sendLikeScore(player, -1);
            }
            liveStatus = "disabled in a shared world";
            return;
        }
        var profile = server.getSingleplayerProfile();
        var owner = profile == null ? null : server.getPlayerList().getPlayer(profile.id());
        if (owner == null || !allowed(owner)) { stopLive(); return; }
        if (feed == null) {
            try { feed = new TikToolsFeed(live.endpoint(System.getenv(TikToolsConfig.KEY_ENV))); }
            catch (IllegalArgumentException ignored) {
                live = TikToolsConfig.OFF;
                liveStatus = "set TIKTOOLS_API_KEY in the Minecraft process environment and reopen";
                say(owner, "TikTools: " + liveStatus);
                return;
            }
        }
        feed.tick();
        var status = feed.status();
        // Don't send a chat line for each dropped activity message or each reconnect attempt.
        var headline = status.split(" · activity messages dropped:", 2)[0];
        if (!headline.equals(lastStatus)) {
            lastStatus = headline;
            if (headline.startsWith("LIVE room connected") || headline.contains("events may have been missed")
                || headline.contains("rejected")) say(owner, "TikTools: " + headline);
        }
        sendLikeScore(owner, settings.portrait().enabled() ? feed.likesSnapshot().total() : -1);
        for (var event : feed.drain()) {
            if (event.gift() == null) {
                String detail = "";
                if (event.kind().equals("like")) {
                    var before = wallet(owner);
                    var after = before.liveLikes(live, event.room(), event.totalLikes(), event.likes(), feed.rewardsPaused());
                    if (after != before) wallet(owner, after);
                    if (after.points() > before.points()) detail = "+" + (after.points() - before.points()) + " points";
                }
                if (!event.text().isEmpty()) present(owner, event.kind(), event.text() + (detail.isEmpty() ? "" : " — " + detail),
                    null, true, event.text(), detail, event.likes());
                continue;
            }
            var g = event.gift();
            lastGift = "Last finalized gift: ID " + (g.id().isEmpty() ? "missing" : g.id())
                + " · recipient " + (g.recipient().isEmpty() ? "missing" : g.recipient())
                + " · count " + (g.count() == 0 ? "invalid" : g.count())
                + " · transaction ID " + (g.transaction().isEmpty() ? "missing" : "present");
            String reason = g.refusal(live, feed.rewardsPaused());
            if (reason.isEmpty()) {
                var reward = g.reward(live);
                var before = wallet(owner);
                if (before.hasLiveGift(reward)) {
                    lastGift += " · not credited: already processed";
                    continue;
                }
                if (gift(owner, reward.rule(), reward.key(), reward.count(), reward.viewer(), reward, g.soundDiamonds()) != 0) {
                    int delta = wallet(owner).points() - before.points();
                    lastGift += " · applied: " + (delta > 0 ? "+" : "") + delta + " points"
                        + (delta == 0 ? " (rule value or balance limit)" : "");
                    continue;
                }
                reason = "local gift rule unavailable";
            }
            lastGift += " · not credited: " + reason;
            present(owner, "gift", event.text(), null, true, event.text(), "", 0, g.soundDiamonds());
        }
    }

    private void sendLikeScore(ServerPlayer player, long total) {
        if (total != lastLikeScore && ServerPlayNetworking.canSend(player, LikeScorePacket.TYPE)) {
            ServerPlayNetworking.send(player, new LikeScorePacket(total));
            lastLikeScore = total;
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
        present(p, kind, text, override, liveEvent, bannerText, detail, likes, 0);
    }
    private void present(ServerPlayer p, String kind, String text, Alerts.Cue override, boolean liveEvent,
                         String bannerText, String detail, int likes, long giftDiamonds) {
        if (settings.chat().contains(kind)) {
            var color = switch (kind) {
                case "gift" -> net.minecraft.ChatFormatting.GOLD;
                case "follow", "share" -> net.minecraft.ChatFormatting.LIGHT_PURPLE;
                default -> net.minecraft.ChatFormatting.AQUA;
            };
            p.sendSystemMessage(Component.literal(liveEvent ? "[TikTok · LIVE] " : "[TikTok · Test] ").withStyle(color)
                .append(Component.literal(text).withStyle(net.minecraft.ChatFormatting.WHITE)));
        }
        var options = settings.alerts();
        var cue = override == null ? options.events().get(kind) : override;
        if (cue != Alerts.Cue.OFF && (options.sounds() || options.particles())
            && (options.sounds() || cue != Alerts.Cue.PING)
            && (kind.equals("gift") ? giftCooldown : kind.equals("like") ? likeCooldown : alertCooldown).allow(p.level().getServer().getTickCount(),
                kind.equals("like") ? Math.max(60, options.cooldownTicks()) : options.cooldownTicks())) {
            cue.play(p, options, kind, giftDiamonds);
        }
        var portrait = settings.portrait();
        if (portrait.shows(kind) && allowed(p) && ServerPlayNetworking.canSend(p, AlertBannerPacket.TYPE))
            ServerPlayNetworking.send(p, new AlertBannerPacket(kind, bannerText, detail, liveEvent, portrait.verticalPercent(), likes));
    }
    private int gift(ServerPlayer p, String key, String id, int count, String viewer) {
        return gift(p, key, id, count, viewer, null, 0);
    }
    private int gift(ServerPlayer p, String key, String id, int count, String viewer, TikToolsEvent.Reward reward, long giftDiamonds) {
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
        try { after = liveEvent ? before.liveGift(reward, rule.points()) : before.gift(id, rule.points(), count); }
        catch (IllegalArgumentException e) { say(p, "Invalid gift event identifier (1–128 letters, digits, dots, underscores, colons or hyphens; starts with a letter or digit)."); return 0; }
        if (before == after) { if (!liveEvent) say(p, "Already processed: " + id); return 0; }
        wallet(p, after);
        boolean applied = rule.effect() != null && p.addEffect(new MobEffectInstance(rule.effect(), rule.seconds() * 20, rule.level() - 1));
        int delta = after.points() - before.points();
        String sent = ViewerText.clean(viewer, liveEvent ? 100 : 48) + " sent " + count + " × " + key;
        String points = (delta > 0 ? "+" : "") + delta + " points";
        present(p, "gift", sent + " — " + points + (applied ? " · effect applied" : "") + ". Thanks!",
            rule.cue(), liveEvent, sent, points, 0, giftDiamonds);
        return 1;
    }
}
