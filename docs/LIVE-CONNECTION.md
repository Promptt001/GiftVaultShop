# Connect your TikTok LIVE with TikTools

**TikTools is the only live-event provider in Gift Vault Shop.** Keep sending picture and sound from Open Broadcaster Software (OBS) through Restream to TikTok as before. Minecraft makes its own outbound encrypted WebSocket connection, a connection that stays open so events arrive as they happen. It needs no inbound port, relay server, TikTok password or Restream stream key.

TikTools is a third-party service, not TikTok. Check its terms, TikTok's rules for your account and your obligations for handling viewer data. [TikTools Basic](https://tik.tools/pricing) is the intended plan for one broadcaster; the listed eight-hour limit is per connection. Confirm pricing and limits when you subscribe. Paying does not guarantee recovery of missed gifts.

## Set up wallet rewards (default)

Copy [the example](../examples/gift-vault-tiktools.json) to `config/gift-vault-tiktools.json` in your Minecraft instance. Set `username` to your TikTok handle and `recipientUserId` to your verified numeric TikTok user ID **in quotes**. Map each TikTools gift ID you accept to a rule in `gift-vault-shop.json`. The example leaves out `mode`, so a complete configuration uses rewards. You can also set `"mode": "rewards"` explicitly. If upgrading from a config that explicitly says `read_only` or `off`, either remove the `mode` line or set it to `rewards` after filling in the reward fields. The mod does not rewrite your settings. With no file, or with incomplete reward settings, it does not connect.

The [TikTools event example](https://tik.tools/websocket) shows `5655` for Rose, but verify what your feed sends. The mod accepts a gift for rewards only when the event confirms completion (`repeatEnd: true` for a streak, or a numeric non-streak `giftType` with `combo: false`), supplies a final count from 1 to 999, matches your configured recipient and a mapped gift ID, and contains a usable transaction ID. It does not use gift names, timestamps or message IDs as substitutes. Gifts that fail these checks do not change points or apply a gift status effect.

Each credited gift is recorded with the wallet using the recipient, gift ID and transaction ID. A replay of the same gift does not pay again; different gift IDs in one transaction can both pay. Older wallet entries did not store the gift ID, so a transaction already credited by an older build stays blocked for that recipient. Do not downgrade a wallet used with this build and rely on the old build to recognize new entries. A streak that never reports completion is not credited based on silence alone. A live gift awards ten times the positive points in its local rule, per gift unit. A Rose mapped to a 5-point rule awards 50 points; a streak of three awards 150. Negative and zero rules, effects and simulator values are unchanged. Points never go below zero; no real-money debit occurs.

## Connect and check it in a private world

1. Set `TIKTOOLS_API_KEY` in the environment of the **Minecraft game process**. Do not put the key in JSON, source control, screenshots or commands typed into chat. On Debian with Bash, close any already-running launcher. From a private terminal, run the following, type the key at the prompt, then start your usual launcher **from that same shell**. Some launchers manage child environments separately; check that the game inherits the variable.

   ```bash
   read -rsp 'TikTools key: ' TIKTOOLS_API_KEY; printf '\n'
   export TIKTOOLS_API_KEY
   # Start your usual Minecraft launcher from this shell.
   ```

   The key is used in the encrypted provider connection as required by TikTools. Clear it from the shell with `unset TIKTOOLS_API_KEY` after launching; this does not remove it from already-started processes. Avoid enabling detailed network logging or sharing full logs without checking them.
2. Open a disposable private single-player world, start your LIVE independently, and run `/giftlive status`. Expect `LIVE room connected` once TikTools reports the room. If the world is paused, resume play so Minecraft can process events. Dedicated worlds and worlds shared over the local network are not supported. Reopen the world after editing the configuration.
3. Check that enabled comments, follows, likes, shares, joins and finished gifts appear as `[TikTok · LIVE]`. Likes arrive in batches. For a gift you receive, `/giftlive status` shows the numeric gift and recipient IDs, count, whether a transaction ID was present, and whether rewards were applied or why they were skipped. It does not show the key or the raw transaction ID. Confirm the recipient independently, especially when streaming with guests. Use `/giftsim balance` to check the wallet and follow the [playtest checklist](PLAYTEST.md) before using rewards in a world you care about.

## Optional: display events without rewards

Set `"mode": "read_only"` explicitly if you want to preview events without granting rewards, for example while checking gift IDs. Read-only needs a username and a TikTools key, but does not require a recipient or gift rules. It uses your display, sound and particle settings without changing the wallet or applying live gift effects. The `/giftsim` commands are separate and simulated gifts **do** change the wallet. To disable TikTools entirely, use `"mode": "off"` or leave the file absent.

## LIVE Likes and points

The portrait scoreboard shows the latest reported room total once TikTools sends it, including in read-only mode. In rewards mode, the first valid like batch for a room establishes a baseline. Later batches can earn one point per new like, up to the smaller of the batch size and the increase in room total. This avoids paying for old likes, a replayed batch or unobserved batches after a gap. Batches without a usable room total or batch size do not earn points. The baseline is saved with your wallet so reopening a world does not reset it. Simulated likes do not change the scoreboard or wallet.

## Disconnects and busy streams

The mod reconnects with delays, stops retrying on explicit authentication rejection, and closes the connection when leaving the world or publishing it to the local network. `/giftlive status` reports connection state, possible gaps and dropped activity messages. A disconnect can lose events even when the reconnect works: TikTools does not document full replay of this event feed. If the reward-eligible gift queue fills, the mod refuses new eligible gift events until you reopen the world. Accepted gifts still process normally. Likes use a separate bounded queue from gifts and chat; if it fills, dropped batches are reported and not backfilled. The room counter can include those likes even though the wallet and viewer board do not. Ordinary activity and display-only gifts can be dropped separately. On normal private-world exit, the mod closes intake and applies remaining accepted rewards before Minecraft saves the owner. This does not recover events that never reached the queue or promise recovery after a crash. Before Minecraft attempts to share a private world, the mod closes intake and settles accepted rewards while the world is still private. If sharing fails, the feed can reconnect without resetting the live leaderboards for the same room or clearing existing backlog warnings and gift overflow lockout. Events during the interruption are not guaranteed to replay. No rewards are processed while the world is shared. Keep the game unpaused while streaming and check the status after an interruption. The 0.7.2 alpha update has not been playtested on your broadcast.
