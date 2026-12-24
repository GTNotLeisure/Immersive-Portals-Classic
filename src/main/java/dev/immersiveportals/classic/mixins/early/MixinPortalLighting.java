package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalRenderAccess;

@Mixin(World.class)
public abstract class MixinPortalLighting {

    /*
     * Only read operations borrow the snapshot. The live world keeps its provider and all mutable chunk access.
     */
    @ModifyReceiver(
        method = { "getBlock", "getBlockMetadata", "canBlockSeeTheSky", "getFullBlockLightValue",
            "getBlockLightValue_do", "getHeightValue", "getSkyBlockTypeBrightness", "getSavedLightValue",
            "getPrecipitationHeight",
            "getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;Lnet/minecraft/command/IEntitySelector;)Ljava/util/List;",
            "selectEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;Lnet/minecraft/command/IEntitySelector;)Ljava/util/List;" },
        at = {
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/World;getChunkFromChunkCoords(II)Lnet/minecraft/world/chunk/Chunk;"),
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/World;getChunkFromBlockCoords(II)Lnet/minecraft/world/chunk/Chunk;"),
            @At(value = "INVOKE", target = "Lnet/minecraft/world/World;chunkExists(II)Z") },
        require = 0)
    private World ipclassic$readWorld(World original, int x, int z) {
        var world = PortalRenderAccess.snapshot(original);
        return world == null ? original : world;
    }

    /*
     * Run the installed surface rules against the snapshot, including foliage callbacks on the world itself.
     */
    @Inject(method = "getTopSolidOrLiquidBlock", at = @At("HEAD"), cancellable = true)
    private void ipclassic$surfaceHeight(int x, int z, CallbackInfoReturnable<Integer> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getTopSolidOrLiquidBlock(x, z));
    }

    /*
     * Keep vanilla's distance, invisibility and vulnerability rules. Leave the live player list untouched.
     */
    @ModifyExpressionValue(
        method = { "getClosestPlayer", "getClosestVulnerablePlayer", "getPlayerEntityByName", "func_152378_a" },
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/World;playerEntities:Ljava/util/List;"),
        require = 0)
    private List<EntityPlayer> ipclassic$players(List<EntityPlayer> original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.playerEntities;
    }

    /*
     * An entity from the observer's world has no position in the target coordinate system.
     */
    @Inject(
        method = { "getClosestPlayerToEntity", "getClosestVulnerablePlayerToEntity" },
        at = @At("HEAD"),
        cancellable = true,
        require = 0)
    private void ipclassic$playerOrigin(Entity entity, double distance, CallbackInfoReturnable<EntityPlayer> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null && (entity == null || entity.worldObj != world)) result.setReturnValue(null);
    }

    @ModifyExpressionValue(
        method = { "getBiomeGenForCoords", "getWorldChunkManager", "getSkyBlockTypeBrightness", "getLightBrightness",
            "isDaytime", "getCurrentMoonPhaseFactor", "getSunBrightness", "getSkyColor", "getCloudColour",
            "getFogColor", "getStarBrightness", "isBlockHighHumidity", "getActualHeight", "getHorizon" },
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/World;provider:Lnet/minecraft/world/WorldProvider;"),
        require = 0)
    private WorldProvider ipclassic$provider(WorldProvider original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.provider;
    }

    @ModifyReturnValue(method = "getWorldTime", at = @At("RETURN"))
    private long ipclassic$clock(long original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getWorldTime();
    }

    @ModifyReturnValue(method = "getTotalWorldTime", at = @At("RETURN"))
    private long ipclassic$ticks(long original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getTotalWorldTime();
    }

    @ModifyReturnValue(method = "getCelestialAngle", at = @At("RETURN"))
    private float ipclassic$angle(float original, float partialTick) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getCelestialAngle(partialTick);
    }

    @ModifyReturnValue(method = "getMoonPhase", at = @At("RETURN"))
    private int ipclassic$moon(int original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getMoonPhase();
    }

    @ModifyReturnValue(method = "getRainStrength", at = @At("RETURN"))
    private float ipclassic$rain(float original, float partialTick) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getRainStrength(partialTick);
    }

    @ModifyReturnValue(method = "getWeightedThunderStrength", at = @At("RETURN"))
    private float ipclassic$thunder(float original, float partialTick) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.getWeightedThunderStrength(partialTick);
    }

    @ModifyReturnValue(method = "blockExists", at = @At("RETURN"))
    private boolean ipclassic$received(boolean original, int x, int y, int z) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.blockExists(x, y, z);
    }

    @Inject(method = "checkChunksExist", at = @At("HEAD"), cancellable = true)
    private void ipclassic$coverage(int x, int y, int z, int endX, int endY, int endZ,
        CallbackInfoReturnable<Boolean> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.checkChunksExist(x, y, z, endX, endY, endZ));
    }

    @Inject(method = "isBlockNormalCubeDefault", at = @At("HEAD"), cancellable = true)
    private void ipclassic$cube(int x, int y, int z, boolean fallback, CallbackInfoReturnable<Boolean> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.isBlockNormalCubeDefault(x, y, z, fallback));
    }

    @ModifyExpressionValue(
        method = "getBlockLightValue_do",
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/World;skylightSubtracted:I"),
        require = 0)
    private int ipclassic$darkening(int original) {
        var world = PortalRenderAccess.snapshot(this);
        return world == null ? original : world.skylightSubtracted;
    }

    @Inject(method = "getLightBrightnessForSkyBlocks", at = @At("HEAD"), cancellable = true)
    private void ipclassic$packedLight(int x, int y, int z, int minimum, CallbackInfoReturnable<Integer> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getLightBrightnessForSkyBlocks(x, y, z, minimum));
    }

    /*
     * World can otherwise fall through to its list of pending local block entities when the remote cell is empty.
     */
    @Inject(method = "getTileEntity", at = @At("HEAD"), cancellable = true)
    private void ipclassic$tile(int x, int y, int z, CallbackInfoReturnable<TileEntity> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getTileEntity(x, y, z));
    }

    @Inject(method = "getBlockLightOpacity(III)I", at = @At("HEAD"), remap = false, cancellable = true)
    private void ipclassic$opacity(int x, int y, int z, CallbackInfoReturnable<Integer> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getBlockLightOpacity(x, y, z));
    }

    @Inject(method = "getChunkHeightMapMinimum", at = @At("HEAD"), cancellable = true)
    private void ipclassic$minimumHeight(int x, int z, CallbackInfoReturnable<Integer> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getChunkHeightMapMinimum(x, z));
    }

    @Inject(
        method = "isSideSolid(IIILnet/minecraftforge/common/util/ForgeDirection;Z)Z",
        at = @At("HEAD"),
        remap = false,
        cancellable = true)
    private void ipclassic$side(int x, int y, int z, ForgeDirection side, boolean fallback,
        CallbackInfoReturnable<Boolean> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.isSideSolid(x, y, z, side, fallback));
    }
}
