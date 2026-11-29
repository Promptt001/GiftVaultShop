package dev.giftshop.meteor;

import dev.giftshop.ViewerBoardView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.hud.*;
import meteordevelopment.meteorclient.utils.render.color.Color;

public final class GiftVaultAddon extends MeteorAddon {
    private static final HudGroup GROUP = new HudGroup("Gift Vault");
    private static final HudElementInfo<Board> LIKES = new HudElementInfo<>(GROUP, "gift-vault-likes", "Gift Vault Likes",
        "Ranks TikTok viewers by likes seen in this room.", GiftVaultAddon::likes);
    private static final HudElementInfo<Board> GIFTS = new HudElementInfo<>(GROUP, "gift-vault-gifts", "Gift Vault Gifts",
        "Ranks TikTok viewers by gift value or quantity seen in this room.", GiftVaultAddon::gifts);

    private static Board likes() { return new Board(LIKES, false); }
    private static Board gifts() { return new Board(GIFTS, true); }
    @Override public void onInitialize() { Hud.get().register(LIKES); Hud.get().register(GIFTS); }
    @Override public String getPackage() { return "dev.giftshop.meteor"; }

    private enum Source { Live, Test }
    private enum GiftMetric { Value, Quantity }

    private static final class Board extends HudElement {
        private static final Color INK = new Color(255, 255, 255);
        private static final Color BACKGROUND = new Color(22, 24, 34, 225);
        private final boolean gifts;
        private final Setting<Integer> count, width;
        private final Setting<Double> scale;
        private final Setting<Source> source;
        private final Setting<GiftMetric> metric;
        private final Setting<Boolean> background;

        Board(HudElementInfo<?> info, boolean gifts) {
            super(info);
            this.gifts = gifts;
            var group = settings.getDefaultGroup();
            count = group.add(new IntSetting.Builder().name("rows").description("Maximum ranked viewers to show.")
                .defaultValue(3).range(1, 10).sliderRange(1, 10).build());
            width = group.add(new IntSetting.Builder().name("width").description("Panel width in Meteor editor pixels.")
                .defaultValue(200).range(90, 500).sliderRange(90, 500).build());
            scale = group.add(new DoubleSetting.Builder().name("text-scale").description("Size of the on-screen text.")
                .defaultValue(1).range(0.5, 2).sliderRange(0.5, 2).build());
            source = group.add(new EnumSetting.Builder<Source>().name("source").description("Live stream or simulator only.")
                .defaultValue(Source.Live).build());
            metric = gifts ? group.add(new EnumSetting.Builder<GiftMetric>().name("rank-by").description("Total reported diamonds or gift quantity.")
                .defaultValue(GiftMetric.Value).build()) : null;
            background = group.add(new BoolSetting.Builder().name("background").description("Draw a dark panel behind the text.")
                .defaultValue(true).build());
            setSize(200, 36);
        }

        private List<ViewerBoardView.Row> displayedRows() {
            boolean test = source.get() == Source.Test;
            boolean value = gifts && metric.get() == GiftMetric.Value;
            var snapshot = ViewerBoardView.inPrivateWorld();
            return gifts ? (value ? (test ? snapshot.testGiftValues() : snapshot.liveGiftValues())
                : (test ? snapshot.testGiftCounts() : snapshot.liveGiftCounts())) : (test ? snapshot.testLikes() : snapshot.liveLikes());
        }

        @Override public void tick(HudRenderer renderer) {
            int lines = 1 + Math.max(1, Math.min(count.get(), displayedRows().size()));
            setSize(width.get(), lines * lineHeight(renderer) + 8);
        }

        @Override public void render(HudRenderer renderer) {
            var rows = displayedRows();
            if (rows.isEmpty() && !isInEditor()) return;
            boolean test = source.get() == Source.Test;
            boolean value = gifts && metric.get() == GiftMetric.Value;
            String label = gifts ? (value ? "Gift value" : "Gift count") : "Top likes";
            var lines = new ArrayList<>(List.of((test ? "Test: " : "") + label));
            double textScale = scale.get();
            int panel = getWidth();
            for (int i = 0; i < Math.min(count.get(), rows.size()); i++) {
                var row = rows.get(i);
                String score = String.format(Locale.ROOT, "  %,d", value ? row.value() : row.count());
                String prefix = (i + 1) + ". ";
                String rowName = fit(renderer, row.name(), panel - 12 - renderer.textWidth(prefix + score, true, textScale), textScale);
                lines.add(rowName.isEmpty() ? prefix + score.stripLeading() : prefix + rowName + score);
            }
            if (rows.isEmpty()) lines.add("No events yet");
            double height = lineHeight(renderer);
            if (background.get()) renderer.quad(x, y, panel, getHeight(), BACKGROUND);
            for (int i = 0; i < lines.size(); i++)
                renderer.text(fit(renderer, lines.get(i), panel - 12, textScale), x + 6, y + 4 + i * height, INK, true, textScale);
        }

        private double lineHeight(HudRenderer renderer) { return Math.ceil(renderer.textHeight(true, scale.get())) + 2; }

        private static String fit(HudRenderer renderer, String text, double available, double scale) {
            if (available <= 0) return "";
            if (renderer.textWidth(text, true, scale) <= available) return text;
            while (!text.isEmpty()) {
                text = text.substring(0, text.offsetByCodePoints(text.length(), -1));
                if (renderer.textWidth(text + "…", true, scale) <= available) return text + "…";
            }
            return "";
        }
    }
}
