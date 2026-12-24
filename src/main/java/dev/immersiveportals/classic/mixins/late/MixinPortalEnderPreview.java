package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import crazypants.enderio.gui.IoConfigRenderer;
import dev.immersiveportals.classic.client.PortalTileView;

@Mixin(value = IoConfigRenderer.class, remap = false)
public abstract class MixinPortalEnderPreview {

    @Shadow
    @Final
    @Mutable
    private World world;

    // InnerBA captures this field immediately afterwards for RenderBlocks.
    @Inject(
        method = "<init>(Ljava/util/List;)V",
        at = @At(
            value = "FIELD",
            target = "Lcrazypants/enderio/gui/IoConfigRenderer;world:Lnet/minecraft/world/World;",
            opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER))
    private void ipclassic$menuWorld(CallbackInfo callback) {
        world = PortalTileView.world(world);
    }
}
