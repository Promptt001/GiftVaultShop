package dev.giftshop;

import java.util.List;
import net.minecraft.client.Minecraft;

/** Read-only bridge for the optional Meteor add-on. No credentials, event IDs or wallet state. */
public final class ViewerBoardView {
    private ViewerBoardView() {}
    public record Row(String name, long count, long value) {}
    public record Snapshot(List<Row> liveLikes, List<Row> liveGiftCounts, List<Row> liveGiftValues,
                           List<Row> testLikes, List<Row> testGiftCounts, List<Row> testGiftValues) {}
    static final Snapshot EMPTY = new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    static volatile Snapshot current = EMPTY;

    public static Snapshot inPrivateWorld() {
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        return client.player != null && server != null && !server.isPublished() ? current : EMPTY;
    }
}
