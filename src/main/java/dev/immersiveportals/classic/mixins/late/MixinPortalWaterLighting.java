package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.sinthoras.hydroenergy.blocks.HEWater;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SectionIds;
import dev.immersiveportals.classic.config.PortalConfig;

@Pseudo
@Mixin(targets = "com.sinthoras.hydroenergy.client.light.HELightChunk", remap = false)
public abstract class MixinPortalWaterLighting {

    /*
     * Only the scanner's local reference can become null. The chunk and all water callbacks remain untouched.
     */
    @ModifyVariable(
        method = "parseChunk(Lnet/minecraft/world/chunk/Chunk;)V",
        at = @At("STORE"),
        ordinal = 0,
        require = 0)
    private ExtendedBlockStorage ipclassic$waterSection(ExtendedBlockStorage section, Chunk chunk) {
        if (section == null || chunk == null
            || !PortalConfig.seamlessTravel
            || !PortalConfig.prepareDimensions
            || chunk.getClass() != Chunk.class) return section;
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()
            || client.theWorld != chunk.worldObj
            || !PortalHandoff.receivingTerrain(chunk.worldObj)) return section;
        var ids = SectionIds.read(section);
        if (ids == null) return section;
        try {
            return ipclassic$mayContainWater(ids) ? section : null;
        } catch (RuntimeException | LinkageError incompatible) {
            return section;
        }
    }

    @Unique
    @Optional.Method(modid = Mods.Id.HYDRO_ENERGY)
    private static boolean ipclassic$mayContainWater(SectionIds ids) {
        return ids.mayContain(HEWater.class);
    }
}
