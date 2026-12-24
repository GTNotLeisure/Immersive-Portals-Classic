package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockRailPowered;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.server.PortalRails;

@Mixin(BlockRailPowered.class)
public abstract class MixinPortalRailPowered {

    /**
     * Continues powered-rail signal propagation seamlessly across portals (up to vanilla's 8-block chain).
     */
    @Inject(method = "func_150058_a", at = @At("HEAD"), cancellable = true)
    private void ipclassic$poweredAcrossPortal(World world, int x, int y, int z, int meta, boolean forward, int depth,
        CallbackInfoReturnable<Boolean> cir) {
        if (!(world instanceof WorldServer ws)) return;
        Boolean remote = PortalRails
            .poweredChainAcross(ws, (BlockRailPowered) (Object) this, x, y, z, meta, forward, depth);
        if (remote != null) cir.setReturnValue(remote);
    }
}
