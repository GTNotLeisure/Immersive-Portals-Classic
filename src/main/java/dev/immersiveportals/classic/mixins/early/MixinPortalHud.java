package dev.immersiveportals.classic.mixins.early;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.PortalHandoff;

@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.hudcaching.HUDCaching", remap = false)
public abstract class MixinPortalHud {

    @Unique
    private static long ipclassic$hudRevision;

    // Let Angelica perform its normal redraw, including its per-overlay capture and refresh timer.
    @ModifyExpressionValue(
        method = "renderCachedHud",
        at = @At(
            value = "FIELD",
            opcode = Opcodes.GETSTATIC,
            target = "Lcom/gtnewhorizons/angelica/hudcaching/HUDCaching;dirty:Z"),
        require = 0)
    private static boolean ipclassic$refreshOnArrival(boolean dirty) {
        long revision = PortalHandoff.hudRevision();
        if (revision == ipclassic$hudRevision) return dirty;
        ipclassic$hudRevision = revision;
        return true;
    }
}
