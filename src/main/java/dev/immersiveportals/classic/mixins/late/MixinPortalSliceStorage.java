package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraftforge.fluids.Fluid;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.render.PortalSliceHandoff;

@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice", remap = false)
public abstract class MixinPortalSliceStorage implements PortalSliceHandoff.Storage {

    @Shadow
    @Final
    private WorldClient world;

    @Shadow
    @Final
    private Block[][] blockArrays;

    @Shadow
    @Final
    private int[][] metadataArrays;

    @Shadow
    @Final
    private Fluid[][] fluidArrays;

    @Override
    public void ipclassic$retireRows(WorldClient source) {
        if (world == source) PortalSliceHandoff.retire(world, blockArrays, metadataArrays, fluidArrays);
    }

    /*
     * The first loop allocates rows after the constructor creates its outer tables.
     */
    @ModifyExpressionValue(
        method = "<init>(Lnet/minecraft/client/multiplayer/WorldClient;)V",
        at = @At(
            value = "FIELD",
            target = "Lcom/gtnewhorizons/angelica/rendering/celeritas/world/WorldSlice;SECTION_LENGTH:I",
            opcode = Opcodes.GETSTATIC,
            ordinal = 0),
        require = 0)
    private int ipclassic$initializeRows(int length) {
        return length == 3 && blockArrays != null
            && blockArrays.length > 0
            && blockArrays[0] == null
            && PortalSliceHandoff.initialize(world, blockArrays, metadataArrays, fluidArrays) ? 0 : length;
    }
}
