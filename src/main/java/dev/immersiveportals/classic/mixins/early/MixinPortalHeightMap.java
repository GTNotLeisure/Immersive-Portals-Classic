package dev.immersiveportals.classic.mixins.early;

import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SectionIds;
import dev.immersiveportals.classic.config.PortalConfig;

@Mixin(value = Chunk.class, priority = 1100)
public abstract class MixinPortalHeightMap {

    @Shadow
    public World worldObj;

    @Shadow
    private ExtendedBlockStorage[] storageArrays;

    @Unique
    private static Block[] ipclassic$blockOrder = new Block[4096];

    @Unique
    private static final int[] ipclassic$runStarts = new int[4097];

    @Unique
    private boolean ipclassic$canReadLayers() {
        if (!PortalConfig.seamlessTravel || !PortalConfig.prepareDimensions
            || !PortalHandoff.receivingTerrain(worldObj)
            || ((Object) this).getClass() != Chunk.class
            || storageArrays.length != 16) return false;
        var client = Minecraft.getMinecraft();
        return client != null && client.theWorld == worldObj
            && client.func_152345_ab()
            && !Mods.LiquidLogged.isModLoaded()
            && !Mods.Supernova.isModLoaded()
            && !Mods.Lumi.isModLoaded()
            && !Mods.RPLE.isModLoaded()
            && Blocks.air.getClass() == BlockAir.class
            && Block.getBlockById(0) == Blocks.air;
    }

    /*
     * ChunkAPI has finished decoding every data manager at this call. Do not publish partial counts on a fallback.
     */
    @WrapWithCondition(
        method = "fillChunk",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;removeInvalidBlocks()V"),
        require = 0)
    private boolean ipclassic$recount(ExtendedBlockStorage section) {
        if (!ipclassic$canReadLayers() || !(section instanceof AccessorPortalSectionCount counts)) return true;
        var ids = SectionIds.read(section);
        var order = ipclassic$blockOrder;
        if (ids == null || order == null) return true;
        /*
         * Only the client thread borrows this buffer. A nested fill during registry or tick callbacks stays native.
         */
        ipclassic$blockOrder = null;
        int blocks = 0;
        int runs = 0;
        var starts = ipclassic$runStarts;
        try {
            int layers = 0;
            for (int y = 0; y < 16; y++) if (!ids.emptyLayer(y)) layers |= 1 << y;
            /*
             * Each occupied span has two transitions, including the exclusive end at layer 16.
             */
            int boundaries = layers ^ (layers << 1);
            int previous = 0;
            /*
             * Store one reference per consecutive run in native X, Y, Z order. Air has no tick callback.
             */
            for (int x = 0; x < 16; x++) {
                for (int mask = boundaries; mask != 0; mask &= mask - 1) {
                    int start = Integer.numberOfTrailingZeros(mask) << 8;
                    mask &= mask - 1;
                    int end = Integer.numberOfTrailingZeros(mask) << 8;
                    for (int i = start | x; i < end; i += 16) {
                        int stored = ids.get(i);
                        if (stored == 0) continue;
                        if (stored != previous) {
                            var block = Block.getBlockById(stored);
                            if (block == null || block == Blocks.air) return true;
                            starts[runs] = blocks;
                            order[runs++] = block;
                            previous = stored;
                        }
                        blocks++;
                    }
                }
            }
            starts[runs] = blocks;
            int ticking = 0;
            for (int run = 0, i = 0; run < runs; run++) {
                var block = order[run];
                int end = starts[run + 1];
                for (; i < end; i++) if (block.getTickRandomly()) ticking++;
            }
            counts.ipclassic$blockCount(blocks);
            counts.ipclassic$tickCount(ticking);
            return false;
        } finally {
            Arrays.fill(order, 0, runs, null);
            ipclassic$blockOrder = order;
        }
    }

    /*
     * Keep borrowed ID layers local to this height map. Additional light or fluid layers can make air opaque.
     */
    @Inject(method = "generateHeightMap", at = @At("HEAD"), require = 0)
    private void ipclassic$readLayers(CallbackInfo ci, @Share("ipclassic$layers") LocalRef<SectionIds[]> layers) {
        if (!ipclassic$canReadLayers() || Blocks.air.getLightOpacity() != 0) return;
        var ids = new SectionIds[storageArrays.length];
        boolean extended = Mods.EndlessIDs.isModLoaded();
        for (int i = 0; i < storageArrays.length; i++) {
            var section = storageArrays[i];
            if (section == null) continue;
            if (section.getClass() != ExtendedBlockStorage.class) return;
            if (extended) {
                ids[i] = SectionIds.read(section);
                if (ids[i] == null) return;
            }
        }
        layers.set(ids);
    }

    /*
     * Preserve CoreTweaks' ceiling adjustment and let vanilla evaluate opacity from the first block down.
     */
    @ModifyVariable(
        method = "generateHeightMap",
        at = @At(value = "STORE", ordinal = 0),
        index = 4,
        order = 1100,
        require = 0)
    private int ipclassic$skipAir(int ceiling, @Local(index = 2) int x, @Local(index = 3) int z,
        @Share("ipclassic$layers") LocalRef<SectionIds[]> layers) {
        var ids = layers.get();
        if (ids == null || ceiling <= 0 || ceiling > 256 || ((x | z) & ~15) != 0) return ceiling;
        int column = z << 4 | x;
        for (int i = (ceiling - 1) >> 4; i >= 0; i--) {
            var section = storageArrays[i];
            if (section == null) continue;
            var values = ids[i];
            for (int y = 15; y >= 0; y--) {
                boolean air = values != null ? values.get(y << 8 | column) == 0
                    : section.getBlockByExtId(x, y, z) == Blocks.air;
                if (!air) return Math.min(ceiling, (i << 4) + y + 1);
            }
        }
        return 0;
    }
}
