package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.api.PortalBlockRotation;
import ganymedes01.etfuturum.api.PistonBehaviorRegistry;

public class PistonBlocks {

    private PistonBlocks() {}

    public static boolean sticky(Block block, int metadata) {
        return Mods.EtFuturum.isModLoaded() && registeredSticky(block, metadata);
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    private static boolean registeredSticky(Block block, int metadata) {
        return PistonBehaviorRegistry.isStickyBlock(block, metadata);
    }

    public static void register() {
        if (!Mods.aeSupported()) return;
        var quartz = GameRegistry.findBlock(Mods.AppliedEnergistics.getID(), "tile.BlockQuartzPillar");
        if (quartz == null) return;
        // AE2 MetaRotation stores the complete ForgeDirection ordinal of the pillar's up vector.
        PortalBlockRotation.register(quartz, (metadata, rotation) -> {
            if (metadata < 0 || metadata >= ForgeDirection.VALID_DIRECTIONS.length) return -1;
            return rotation.apply(ForgeDirection.getOrientation(metadata))
                .ordinal();
        });
    }
}
