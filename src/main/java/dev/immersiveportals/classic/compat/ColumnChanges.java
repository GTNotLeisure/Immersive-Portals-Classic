package dev.immersiveportals.classic.compat;

import java.util.Arrays;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.falsepattern.endlessids.config.GeneralConfig;
import com.falsepattern.endlessids.mixin.helpers.ChunkBiomeHook;

import cpw.mods.fml.common.Optional;

public class ColumnChanges {

    private ColumnChanges() {}

    /*
     * Compare the two live columns before releasing the old one. No snapshots are kept between packets.
     */
    public static int changedSections(Chunk previous, Chunk replacement) {
        if (previous.getClass() != Chunk.class || replacement.getClass() != Chunk.class
            || Mods.Palettized.isModLoaded()
            || Mods.Lumi.isModLoaded()
            || Mods.RPLE.isModLoaded()
            || !Arrays.equals(previous.heightMap, replacement.heightMap)
            || !sameBiomes(previous, replacement)) return 0xffff;
        var old = previous.getBlockStorageArray();
        var current = replacement.getBlockStorageArray();
        boolean sky = !replacement.worldObj.provider.hasNoSky;
        int changed = 0;
        for (int y = 0; y < 16; y++) {
            if (!sameLayer(old[y], current[y], sky)) changed |= 1 << y;
        }
        return changed;
    }

    private static boolean sameBiomes(Chunk previous, Chunk replacement) {
        if (Mods.EndlessIDs.isModLoaded() && extendedBiomes()) return sameExtendedBiomes(previous, replacement);
        return Arrays.equals(previous.getBiomeArray(), replacement.getBiomeArray());
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static boolean extendedBiomes() {
        return GeneralConfig.extendBiome;
    }

    @Optional.Method(modid = Mods.Id.ENDLESS_IDS)
    private static boolean sameExtendedBiomes(Chunk previous, Chunk replacement) {
        return previous instanceof ChunkBiomeHook before && replacement instanceof ChunkBiomeHook after
            && Arrays.equals(before.getBiomeShortArray(), after.getBiomeShortArray());
    }

    private static boolean sameLayer(ExtendedBlockStorage before, ExtendedBlockStorage after, boolean sky) {
        if (before == null || after == null) return before == after;
        if (before.getClass() != ExtendedBlockStorage.class || after.getClass() != ExtendedBlockStorage.class
            || before.isEmpty() != after.isEmpty()
            || !sameNibbles(before.getBlocklightArray(), after.getBlocklightArray())
            || sky && !sameNibbles(before.getSkylightArray(), after.getSkylightArray())) return false;
        if (Mods.EndlessIDs.isModLoaded()) {
            var ids = SectionIds.read(before);
            return ids != null && ids.sameBlocks(SectionIds.read(after));
        }
        return Arrays.equals(before.getBlockLSBArray(), after.getBlockLSBArray())
            && sameNibbles(before.getBlockMSBArray(), after.getBlockMSBArray())
            && sameNibbles(before.getMetadataArray(), after.getMetadataArray());
    }

    private static boolean sameNibbles(NibbleArray before, NibbleArray after) {
        if (before == null || after == null) return before == after;
        return SectionIds.packed(before) && SectionIds.packed(after) && Arrays.equals(before.data, after.data);
    }
}
