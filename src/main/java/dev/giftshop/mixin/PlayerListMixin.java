package dev.giftshop.mixin;

import dev.giftshop.GiftShop;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @Inject(method = "remove", at = @At("HEAD"))
    private void giftVault$flushBeforeOwnerSave(ServerPlayer player, CallbackInfo ci) {
        GiftShop.flushBeforeSave(player.level().getServer(), player);
    }
}
