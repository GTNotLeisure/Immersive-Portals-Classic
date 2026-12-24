package dev.immersiveportals.classic.mixins.late;

import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalHandoff;

@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice", remap = false)
public abstract class MixinPortalWorldSlice {

    @Unique
    private static volatile Block[] ipclassic$air;

    @WrapOperation(
        method = "<init>(Lnet/minecraft/client/multiplayer/WorldClient;)V",
        at = @At(value = "INVOKE", target = "Ljava/util/Arrays;fill([Ljava/lang/Object;Ljava/lang/Object;)V"),
        require = 0)
    private void ipclassic$initializeSection(Object[] blocks, Object value, Operation<Void> original,
        WorldClient world) {
        if (blocks.length != 4096 || blocks.getClass() != Block[].class
            || value != Blocks.air
            || !PortalHandoff.firstDimensionFrame(world)) {
            original.call(blocks, value);
            return;
        }
        var template = ipclassic$air;
        if (template == null || template[0] != value) {
            template = new Block[4096];
            Arrays.fill(template, value);
            ipclassic$air = template;
        }
        System.arraycopy(template, 0, blocks, 0, blocks.length);
    }
}
