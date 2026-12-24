package dev.immersiveportals.classic.mixins.late;

import java.util.List;
import java.util.Map;

import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockMaterialMapping.BlockIdMaps;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.block_rendering.NbtConditionalIdMap;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.shaderpack.IdMap;
import net.coderbot.iris.shaderpack.materialmap.BlockEntry;
import net.coderbot.iris.shaderpack.materialmap.BlockRenderType;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.block.Block;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.rendering.celeritas.BlockRenderLayer;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalShaderView;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

@Mixin(value = DeferredWorldRenderingPipeline.class, remap = false)
public abstract class MixinPortalMaterialTables {

    // Angelica 2.2.46 owns one IdMap per ShaderPack. Each dimension still has its own program directives.
    @Unique
    private static IdMap ipclassic$sharedMaterials() {
        if (!PortalShaderView.rendering()) return null;
        var pack = Iris.getCurrentPack()
            .orElse(null);
        if (pack == null) return null;
        var ids = pack.getIdMap();
        var host = BlockRenderingSettings.INSTANCE;
        return host.getItemIds() == ids.getItemIdMap() && host.getEntityIds() == ids.getEntityIdMap() ? ids : null;
    }

    @WrapOperation(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/block_rendering/BlockMaterialMapping;createBlockIdMaps(Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;Z)Lnet/coderbot/iris/block_rendering/BlockMaterialMapping$BlockIdMaps;"),
        require = 0)
    private BlockIdMaps ipclassic$blockIds(Int2ObjectMap<List<BlockEntry>> entries, boolean legacy,
        Operation<BlockIdMaps> original) {
        var ids = ipclassic$sharedMaterials();
        var host = BlockRenderingSettings.INSTANCE;
        if (ids != null && entries == ids.getBlockProperties()
            && legacy == ids.hasLegacySection()
            && host.getBlockMetaMatches() != null
            && host.getBlockNbtMap() != null) return new BlockIdMaps(host.getBlockMetaMatches(), host.getBlockNbtMap());
        return original.call(entries, legacy);
    }

    @WrapOperation(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/block_rendering/BlockMaterialMapping;createBlockTypeMap(Ljava/util/Map;)Ljava/util/Map;"),
        require = 0)
    private Map<Block, BlockRenderLayer> ipclassic$layers(Map<NamespacedId, BlockRenderType> entries,
        Operation<Map<Block, BlockRenderLayer>> original) {
        var ids = ipclassic$sharedMaterials();
        var layers = BlockRenderingSettings.INSTANCE.getBlockTypeIds();
        if (ids != null && entries == ids.getBlockRenderTypeMap() && layers != null) return layers;
        return original.call(entries);
    }

    @WrapOperation(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/block_rendering/BlockMaterialMapping;createNamespacedNbtMap(Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;)Lnet/coderbot/iris/block_rendering/NbtConditionalIdMap;"),
        require = 0)
    private NbtConditionalIdMap<NamespacedId> ipclassic$nbtIds(Int2ObjectMap<List<BlockEntry>> entries,
        Operation<NbtConditionalIdMap<NamespacedId>> original) {
        var ids = ipclassic$sharedMaterials();
        if (ids != null) {
            var host = BlockRenderingSettings.INSTANCE;
            if (entries == ids.getItemNbtEntries() && host.getItemNbtMap() != null) return host.getItemNbtMap();
            if (entries == ids.getEntityNbtEntries() && host.getEntityNbtMap() != null) return host.getEntityNbtMap();
        }
        return original.call(entries);
    }

    @WrapWithCondition(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/coderbot/iris/block_rendering/BlockRenderingSettings;setBlockNbtMap(Lnet/coderbot/iris/block_rendering/NbtConditionalIdMap;)V"),
        require = 0)
    private boolean ipclassic$keepTileCache(BlockRenderingSettings settings, NbtConditionalIdMap<Block> rules) {
        // The isolated settings only supply directives on handoff. This setter clears a static position cache.
        return settings == BlockRenderingSettings.INSTANCE || rules != BlockRenderingSettings.INSTANCE.getBlockNbtMap()
            || ipclassic$sharedMaterials() == null;
    }

    @WrapWithCondition(
        method = "<init>",
        at = @At(value = "INVOKE", target = "Lnet/coderbot/iris/uniforms/ItemMaterialHelper;clearCache()V"),
        require = 0)
    private boolean ipclassic$keepItemCache() {
        return ipclassic$sharedMaterials() == null;
    }
}
