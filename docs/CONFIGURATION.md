# Configuration

## Edit settings in game

Run `/giftgui` as the owner of a private single-player world. Use the item categories to change the shop, gift rules, chat switches, sound and particle cues, or portrait banners. In a gift or shop list, **+ Add** creates a draft entry; select an entry to edit or remove it. Use the page arrows if there are more fields than fit on screen. For items and effects, use Minecraft identifiers such as `minecraft:torch` and `minecraft:speed`; leave the effect blank for no effect. Gift cues set to **Inherit** use the general gift cue.

**Save & apply** validates the draft, writes `config/gift-vault-shop.json`, and applies it without reopening the world. Settings are shared by all worlds in this Minecraft installation; the wallet is not edited. If the underlying file changed after opening the editor, close the draft and reopen `/giftgui` to start from the newer file. If the file is already invalid, correct it by hand before opening the editor. If the menu asks for more room, lower Minecraft's GUI scale in Video Settings.

TikTools connection mode, recipient and mappings are still in the separate TikTools file; the service key is not shown or edited. The editor won't remove a gift rule that the running TikTools configuration uses. New local gift rules are not automatically mapped to live gifts.


This file covers local game rules. For the separate `gift-vault-tiktools.json` and how to map actual TikTools gift IDs to those rules, see [Live connection](LIVE-CONNECTION.md).

Open a single-player world once to generate `config/gift-vault-shop.json` in your Fabric instance. Back up the file and save, edit the file, then leave and reopen the world. Settings apply to the whole instance; balances and processed gift identifiers are stored per world. See the [shipped defaults](../examples/gift-vault-shop.json) for a complete valid JavaScript Object Notation (JSON) example.

## Gifts and shop

A gift rule can award points, deduct points, apply a Minecraft status effect, or combine all three. This example deducts three points per gift, attempts ten seconds of Glowing I once per event, and uses a soft descending cue with smoke:

```json
"spark": { "points": -3, "effect": "minecraft:glowing", "seconds": 10, "level": 1, "cue": "drain" }
```

- `points` is an integer from −1,000,000,000 to +1,000,000,000. It defaults to zero and is multiplied by the bundle count. The wallet stays between zero and 1,000,000,000. Points are not TikTok Coins, Diamonds, or money.
- Omit `effect` for points only. `seconds` is 1–300 (default 15); `level` is 1–5 (default 1). Minecraft decides whether an existing status effect is replaced. Some Minecraft effects can harm your character, so try new rules in a disposable save first.
- A `cue` overrides the general gift cue. Rule names can contain lowercase letters, digits, underscores, hyphens, or dots.
- Each shop entry has an `item` identifier, positive `price` in points, and optional `quantity` (default one, at most one stack). The declaration order is the shop display order. The shop shows six offers per page, with the balance at the top. Review shows the cost and resulting balance before you confirm.

### Default catalog

| Offer | Price |
| --- | ---: |
| 16 torches | 5 points |
| 4 cooked beef (steak) | 10 points |
| 16 oak logs | 15 points |
| 4 iron ingots | 25 points |
| 1 shield | 30 points |
| 1 golden apple | 75 points |

A fresh configuration gets these offers. Existing files are never rewritten. To keep your gift and alert settings but adopt the new offers, replace only the `shop` section using `examples/gift-vault-shop.json` from the download, then reopen the world. This does not reset points.

## Chat, sounds and particles

Completed TikTok gifts use the reported diamond value per gift times the final gift count. A total of 1–9 diamonds plays a quieter cue, 10–99 adds a note, and 100 or more plays a stronger celebration. Gifts with no usable value, simulated gifts and the drain cue keep their existing sounds. This works in read-only and rewards modes and does not change points, sound switches or cooldowns.

Set individual `chat` switches to `false` to hide `comment`, `follow`, `like`, `share`, `join`, or `gift`. All six are shown by default. Chat, presentation cues, and the wallet are independent: hiding a gift message does not mute its cue or disable its reward.

| Cue | What it plays |
| --- | --- |
| `off` | Nothing |
| `ping` | A short chime |
| `hearts` | A note and heart particles |
| `sparkle` | An amethyst chime and bright particles |
| `celebrate` | A level-up sound and green particles |
| `drain` | A low note and smoke |

In `alerts`, set `sounds` or `particles` to `false` independently. `events` overrides a cue by event type. The default cue cooldown of `20` game ticks (roughly one second at normal speed) can be set from `5` to `200`. Gifts have their own timer, so a join or follow cannot suppress the next gift sound. Likes also have their own timer and play at most once every three seconds at normal game speed. Events within that interval still appear in chat and gifts still apply; only the cue is skipped. Cues are not queued. Successful purchases play a short villager confirmation, controlled by the same `sounds` switch but separate from the gift cooldown. A cancellation or refusal does not play it. Existing files without an `alerts` section use preset event cues; add `cue` to older gift entries if you want the per-gift overrides from the new default file.

If the shop reports invalid configuration, check `logs/latest.log`. You can move the bad file aside and reopen the world to regenerate defaults without resetting your wallet.

## Portrait alerts for TikTok

The banner sits inside a centred, full-height 9:16 crop. It is drawn by Minecraft; you do not need a separate stream overlay. To move it clear of TikTok's controls, back up `config/gift-vault-shop.json`, then add or edit this **top-level** section and reopen the world. Leave the existing `shop`, `gifts` and `alerts` sections in place.

```json
"portraitAlerts": {
  "enabled": true,
  "verticalPercent": 15,
  "events": {
    "gift": true,
    "follow": true,
    "share": true,
    "like": true,
    "comment": true,
    "join": true
  }
}
```

`verticalPercent` is a whole number from `0` (top) to `100` (bottom). The default is `15`. Comments, follows and gifts appear in the centre; follows and gifts include a thank-you. This height setting applies to the other banners. Existing explicit Comment switches are preserved. Increase it to move those banners down; try `25` or `35` if the top of your stream is busy. Keep the game interface visible. The banner is hidden while the game is paused, and a very small game view can leave too little room to draw it.

If the section is missing, the defaults above apply without the mod rewriting your file. You can set individual event types or turn the counter and all banners off with `enabled: false`. The counter starts at the top of the crop when a live room total arrives, and the banner leaves space below it. These switches do not change chat, sounds, particles or rewards. Gift banners take priority over activity, and likes are grouped without displaying individual names. The display queue is capped and drops old banners during bursts; this has no effect on rewards. A rewarded gift shows the actual points change, while a read-only gift shows no points line. Simulated banners carry a **Test** label.
