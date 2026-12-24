package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.compat.WailaSnapshot;
import mcp.mobius.waila.api.impl.DataAccessorCommon;
import mcp.mobius.waila.overlay.Tooltip;

@Mixin(value = Tooltip.class, remap = false)
public abstract class MixinPortalWailaTooltip {

    @ModifyExpressionValue(
        method = "<init>(Ljava/util/List;Z)V",
        at = @At(
            value = "FIELD",
            target = "Lmcp/mobius/waila/api/impl/DataAccessorCommon;instance:Lmcp/mobius/waila/api/impl/DataAccessorCommon;"),
        require = 0)
    private DataAccessorCommon ipclassic$accessor(DataAccessorCommon original, List<String> text, boolean hasIcon) {
        return WailaSnapshot.accessor(original, text);
    }
}
