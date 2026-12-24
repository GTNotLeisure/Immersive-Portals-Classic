package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.brandon3055.draconicevolution.common.blocks.multiblock.IReactorPart;
import com.brandon3055.draconicevolution.common.blocks.multiblock.ReactorStabilizer;
import com.brandon3055.draconicevolution.common.tileentities.multiblocktiles.reactor.TileReactorCore;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.ReactorMenu;
import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(value = ReactorStabilizer.class, remap = false)
public abstract class MixinPortalReactorPart {

    @WrapOperation(
        method = { "onBlockActivated", "func_149727_a" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/brandon3055/draconicevolution/common/blocks/multiblock/IReactorPart;getMaster()Lcom/brandon3055/draconicevolution/common/tileentities/multiblocktiles/reactor/TileReactorCore;"),
        require = 1)
    private TileReactorCore ipclassic$core(IReactorPart part, Operation<TileReactorCore> original) {
        var selection = PortalContainerSession.currentTarget();
        return selection != null && selection.tile() == part ? ReactorMenu.controller(part) : original.call(part);
    }
}
