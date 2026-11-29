package dev.giftshop;

/** Reward eligibility shared by normal ticks and the pre-save flush. */
final class LiveRewards {
    private LiveRewards() {}

    static Wallet likes(Wallet wallet, TikToolsConfig config, TikToolsEvent event) {
        return wallet.liveLikes(config, event.room(), event.totalLikes(), event.likes(), false);
    }

    static Wallet gift(Wallet wallet, TikToolsEvent.Reward reward, Settings.Rule rule) {
        return wallet.liveGift(reward, rule.points());
    }

    static Wallet finish(TikToolsFeed feed, Wallet wallet, TikToolsConfig config,
                         java.util.Map<String, Settings.Rule> rules, java.util.function.Consumer<Settings.Rule> applied) {
        return settle(feed.finishRewards(), wallet, config, rules, applied);
    }

    static Wallet settle(java.util.List<TikToolsEvent> events, Wallet wallet, TikToolsConfig config,
                         java.util.Map<String, Settings.Rule> rules, java.util.function.Consumer<Settings.Rule> applied) {
        for (var event : events) {
            if (event.gift() == null) {
                wallet = likes(wallet, config, event);
                continue;
            }
            var reward = event.gift().reward(config);
            if (reward == null) continue;
            var rule = rules.get(reward.rule());
            if (rule == null) continue;
            var next = gift(wallet, reward, rule);
            if (next != wallet) applied.accept(rule);
            wallet = next;
        }
        return wallet;
    }
}
