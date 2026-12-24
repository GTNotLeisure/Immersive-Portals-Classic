package dev.immersiveportals.classic.mixins.late;

import java.util.UUID;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import codechicken.nei.NEIClientConfig;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(value = NEIClientConfig.class, remap = false)
public abstract class MixinPortalNeiSave {

    @Shadow
    private static String worldPath;

    @Unique
    private static UUID ipclassic$savedFace;

    @Inject(method = "unloadWorld()V", at = @At("TAIL"), require = 0)
    private static void ipclassic$saved(CallbackInfo ci) {
        ipclassic$savedFace = null;
        if (!PortalConfig.prepareDimensions || !PortalHandoff.changingDimension()) return;
        var client = Minecraft.getMinecraft();
        if (client.getNetHandler() instanceof TravelMessage.Receiver receiver && receiver.ipclassic$seamlessRespawn())
            ipclassic$savedFace = PortalHandoff.terrainFace();
    }

    /*
     * The NEI login packet can arrive after presentation. Consume the matching transfer's save exactly once.
     */
    @WrapWithCondition(
        method = "loadWorld(Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lcodechicken/nei/NEIClientConfig;unloadWorld()V"),
        require = 0)
    private static boolean ipclassic$savePreviousWorld(String destination) {
        var saved = ipclassic$savedFace;
        ipclassic$savedFace = null;
        if (saved == null || saved != PortalHandoff.terrainFace() || !destination.equals(worldPath)) return true;
        var target = Minecraft.getMinecraft().theWorld;
        return target == null || PortalHandoff.destinationPoint(target.provider.dimensionId) == null;
    }
}
