package dev.giftshop.mixin;

import dev.giftshop.GiftShop;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer.MultiplayerScope;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
abstract class IntegratedServerMixin {
    @Inject(method = "stopServer", at = @At("HEAD"))
    private void giftVault$flushBeforeTeardown(CallbackInfo ci) {
        GiftShop.flushBeforeSave((IntegratedServer) (Object) this, null);
    }

    @Inject(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerConnectionListener;startTcpServerListener(Ljava/net/InetAddress;I)V"))
    private void giftVault$beforeShare(MultiplayerScope scope, int port, CallbackInfoReturnable<Boolean> cir) {
        GiftShop.beginSharing((IntegratedServer) (Object) this);
    }

    @Inject(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z", at = @At("RETURN"))
    private void giftVault$afterShare(MultiplayerScope scope, int port, CallbackInfoReturnable<Boolean> cir) {
        GiftShop.endSharingAttempt();
    }
}
