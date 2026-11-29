# Gift Vault Shop 0.7.3 Alpha: Meteor leaderboards

The Meteor add-on puts two independently draggable panels in Minecraft’s heads-up display, the information shown over the game. The main Gift Vault mod still works without Meteor, including the centred follow, gift and comment banners.

## Install both Gift Vault files together

Use Minecraft Java Edition 26.2, Java 25, Fabric Loader 0.19.5 or newer, and Fabric API 0.160.0+26.2 or newer for Minecraft 26.2. For the boards, use **Meteor Client from the 26.2 family**, including builds labelled `26.2-local`. Fabric allows these builds to load the add-on, but only `26.2-35` was used to compile it. The boards have not been tested in-game across other builds.

1. Back up the world and move any older Gift Vault Shop and Gift Vault Meteor Boards files out of `mods`. Keep the existing Gift Vault configuration files and wallet.
2. Put `fabric-gift-shop-0.7.3-alpha.jar` and `gift-vault-meteor-0.7.3-alpha.jar` from this package in `mods`. Do not install the add-on without its matching base mod and Meteor build. If you do not want the boards, install just the base mod.
3. If you need the reference Meteor build, use the [official 26.2-35 artifact](https://maven.meteordev.org/snapshots/meteordevelopment/meteor-client/26.2-SNAPSHOT/meteor-client-26.2-20261009.074120-35.jar). Remove an older Meteor file before replacing it. This package does not redistribute Meteor.
4. Open Meteor’s **HUD** screen, open its editor, right-click an empty area and add **Gift Vault Likes** and **Gift Vault Gifts** from the **Gift Vault** group. If Meteor’s display is off, turn it on. Drag each panel into your stream preview’s crop, leaving the middle clear for notices. Right-click a placed panel to open its settings.

Each board has its own row count (1–10, default 3), width, text size, dark background and **Source** setting. Default **Live** uses only the TikTools stream. **Test** uses only commands you ran in that world and is labelled on-screen. The gift board can rank by **Value** (reported diamonds, TikTok’s gift value unit) or **Quantity** (gift units). A gift without a reported value can contribute to quantity only. An empty board is hidden outside the editor. Use Meteor’s visibility controls to turn either board off without removing it.

The live boards show events observed while the mod is connected, not a complete TikTok history. Both boards require a usable viewer ID or handle. Gifts also need a finalized valid count, gift ID, transaction ID and recipient; the recipient must match if one is configured. A like batch needs a usable message ID or room total. Events can appear in chat without meeting these board requirements. Lost or expired messages are not estimated. The boards keep bounded viewer and recent-event histories in memory; the same room retains its data across a reconnect, a new room clears the live boards, and leaving the world clears both sources. The room-wide like counter and wallet are independent.

Reset just one board with `/giftboard reset live likes`, `/giftboard reset live gifts`, `/giftboard reset test likes`, or `/giftboard reset test gifts`. These commands do not touch points, purchases or wallet replay protection.

## One combined creator check

After offline verification, test in a disposable, unpaused private world. Set both panels to **Test** and check the stream preview rather than only the full Minecraft window. Run these one at a time and wait for each banner to clear (ordinary banners last two seconds, gifts three seconds; a gift can interrupt another kind of banner):

```text
/giftsim comment Ada Nice work!
/giftsim follow Ada
/giftsim like 40 Ada
/giftsim like 20 Bob
/giftsim gift rose meteor-demo-1 1 Ada
/giftsim gift rose meteor-demo-2 3 Bob
```

Use new gift identifiers if you rerun these in the same world. Confirm the centred notices show beside the normal chat path with the configured cues. In `/giftgui`, turn on **Comment** under **Portrait banners** if your existing settings disabled it. Likes should put Ada first; both gift rankings should put Bob first (each simulated gift unit has one synthetic diamond). Resize and drag the panels, then verify visibility in the actual capture. Check `/giftsim balance` before and after `/giftboard reset test likes` and confirm only the test likes panel clears. Simulator gifts can change the test-world wallet. Switch the panels back to **Live** before the broadcast.

For a normal live session, retain the existing [TikTools setup](LIVE-CONNECTION.md). No separate key is needed. Do not buy a gift just to verify the installation.

## Build the add-on from source

Download the pinned Meteor artifact above and verify its SHA-256 checksum: `c84e494dc066133bb1a45bba34d3148f26474f3272bb5865475d63222fc352ae`. From the repository root run `./gradlew build meteorJar -PmeteorJar=/path/to/meteor-client.jar`. The base archive and add-on archive are in `build/libs/`. A plain `./gradlew build` builds the base and checks the add-on’s dependency metadata without needing a Meteor download.
