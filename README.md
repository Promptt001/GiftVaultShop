# Gift Vault Shop

**Give your TikTok LIVE a place in your Minecraft world.** A Rose can fill your points wallet, a Heart can give you Speed and a burst of hearts, and a mischievous Spark can take a few points and make you glow. Spend those points in a shop with prices shown on every item when you’re ready. Viewer comments and activity appear in Minecraft chat, so you can keep playing instead of looking at another screen.

> **TikTools setup:** Without a configuration file, the connection stays off. With a complete [rewards configuration](docs/LIVE-CONNECTION.md), omitting `mode` defaults to rewards. An existing `read_only` or `off` setting stays in effect.

## Install and try it in two minutes

1. Use **Minecraft Java Edition 26.2**, **Java 25**, and **Fabric Loader 0.19.5 or newer** for Minecraft 26.2. Remove the older Gift Vault Shop archive if you have one. Put `mods/fabric-gift-shop-0.7.2-alpha.jar` from the download and **Fabric API 0.160.0+26.2 or newer for 26.2** in that instance’s `mods` folder. Fabric API is the library the mod uses to work with Minecraft. Do not use the Paper Gift Vault plugin here.
2. Start Fabric and open a disposable single-player world. Don’t open it to your local network for this demo.
3. Enter these commands, waiting for each banner to clear before entering the next command:

   ```text
   /giftsim comment Alex That cave looks promising!
   /giftsim follow Jamie
   /giftsim like 25 Jamie
   /giftsim gift rose demo-1 3 Alex
   /giftsim gift heart demo-2 1 Jamie
   /giftsim gift spark demo-3 1 Alex
   /giftshop
   ```

4. Choose torches, then confirm to buy 16 for five points, or cancel to go back. The shop shows your balance, prices and how many more points you need without hovering. Try `/giftsim balance` out of the shop.

Chat messages marked `[TikTok · Test]` are simulated. Simulator gifts do change the world’s real in-game wallet. Use a new identifier for each new gift; repeating an identifier does not award or deduct points again. The balance never goes below zero, and no real money is used.

## Place alerts inside your TikTok crop

A persistent **LIVE Likes** counter shows the TikTools room total at the top of the centre portrait crop. Comments, gifts and follows appear in the middle; gifts and follows include a thank-you. To move share, join and grouped-like banners, use `/giftgui` → **Portrait banners** → **Other banner height (%)**. Existing event switches are respected; turn on **Comment** there if your older config disabled it. To place separate gift and liker boards in your capture, use the [optional Meteor add-on](docs/METEOR.md).

## Edit settings without leaving Minecraft

In your private single-player world, enter `/giftgui`. The item icons lead to gift rules, shop offers, chat messages, sound and particles, and portrait banners. Use the page arrows to see more entries or fields. Choose **Save & apply** to write your changes and use them immediately. Closing with unsaved edits asks whether to discard them. You can still [edit the file by hand](docs/CONFIGURATION.md) if you prefer.

## Make it yours

After opening a world once, edit `config/gift-vault-shop.json` and reopen the world. Choose how much each gift adds or deducts, which Minecraft effect it gives, and whether it gets a chime, hearts, sparkles, celebration, smoke, or no cue. Set individual chat types to show or hide, mute sounds or particles separately, and change what the shop sells. Fresh settings keep comments silent and give joins and likes soft sounds. Existing explicit sound choices stay in place; use `/giftgui` to change them. A gift sounds different from a successful purchase.

- [Meteor leaderboards](docs/METEOR.md) — install and position optional live and test gift and like boards.
- [Configuration reference](docs/CONFIGURATION.md) — gift rules, shop offers, sound and particle cues, and chat switches.
- [Playtest checklist](docs/PLAYTEST.md) — take the shop, wallet and cues through a real Minecraft session.
- [Live connection](docs/LIVE-CONNECTION.md) — set up rewards, map gifts, or opt in to a read-only preview.
- [Static development review](docs/STATIC-REVIEW-0.4.0.md) — what the shop review found and what to prioritize in your own test.

## Build from source

Install Java Development Kit 25. From the repository root, run `./gradlew build` on Linux or macOS, or `gradlew.bat build` on Windows. The wrapper downloads Gradle 9.6.1 on first use, and the build downloads Minecraft and Fabric dependencies. The mod archive is `build/libs/fabric-gift-shop-0.7.2-alpha.jar`. Use `./gradlew runClient` for a development client.

The build runs checks for the wallet, duplicate handling, saving and loading wallet data, alert settings and cooldown, viewer text cleanup, settings saves, and a local WebSocket test for the TikTools connector. It does not exercise the Minecraft window, play audio, or connect to a real stream. The chest-shop and settings layouts were inspired by [LeafClaims](https://github.com/Promptt001/LeafClaims); no LeafClaims code or artwork is included.

The release ZIP includes the base mod, optional Meteor add-on, setup guides and example configuration files. Install only one version of Gift Vault Shop at a time.
