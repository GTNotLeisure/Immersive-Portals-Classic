package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.travel.PlayerPath;
import dev.immersiveportals.classic.travel.PortalCollision;
import dev.immersiveportals.classic.travel.PortalTeleporter;
import dev.immersiveportals.classic.travel.PortalTravel;

@Mixin(NetHandlerPlayServer.class)
public abstract class MixinPortalPosition implements PortalTravel.PlayerMoves {

    @Shadow
    public EntityPlayerMP playerEntity;

    @Shadow
    private double lastPosX;

    @Shadow
    private double lastPosY;

    @Shadow
    private double lastPosZ;

    @Shadow
    private boolean hasMoved;

    @Unique
    private PlayerPath ipclassic$path;

    @Unique
    private boolean ipclassic$portalTransfer;

    @WrapOperation(
        method = "processPlayer",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/WorldServer;getCollidingBoundingBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        require = 0)
    private List<AxisAlignedBB> ipclassic$playerBoxes(WorldServer world, Entity mover, AxisAlignedBB area,
        Operation<List<AxisAlignedBB>> original) {
        return PortalCollision.merge(world, mover, area, original.call(world, mover, area));
    }

    // At this call vanilla has accepted the on-foot move and completed its collision and correction checks.
    @Inject(
        method = "processPlayer",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/player/EntityPlayerMP;handleFalling(DZ)V"),
        require = 0)
    private void ipclassic$accepted(C03PacketPlayer packet, CallbackInfo ci) {
        if (!packet.func_149466_j() || !(playerEntity.worldObj instanceof WorldServer server)) return;
        var registry = PortalRegistry.get(server);
        if (registry.groups()
            .isEmpty()) {
            if (ipclassic$path != null) ipclassic$path.reset();
            return;
        }
        if (ipclassic$path == null) ipclassic$path = new PlayerPath();
        ipclassic$path.accept(
            playerEntity,
            lastPosX,
            lastPosY,
            lastPosZ,
            playerEntity.mcServer.getTickCounter(),
            registry.revision());
    }

    @Override
    public PlayerPath ipclassic$acceptedMoves(int tick) {
        return ipclassic$path != null && ipclassic$path.current(playerEntity, tick) ? ipclassic$path : null;
    }

    @Override
    public boolean ipclassic$awaitingPortal() {
        return ipclassic$portalTransfer && !hasMoved;
    }

    // PlayerAPI moves mountEntity into localMountEntity. Both reach this call just before Forge's own S08.
    @Inject(method = "setPlayerLocation", at = @At("HEAD"), cancellable = true)
    private void ipclassic$positionMount(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        if (PortalTeleporter.positioningMount(playerEntity, x, y, z, yaw, pitch)) {
            ci.cancel();
            return;
        }
        /*
         * Read the old target before a vanilla S08 retry overwrites it.
         */
        ipclassic$portalTransfer = PortalTravel.processing()
            || ipclassic$awaitingPortal() && x == lastPosX && y == lastPosY && z == lastPosZ;
    }

    // A server-side position correction or command teleport must not look like a walk through a portal.
    @Inject(method = "setPlayerLocation", at = @At("RETURN"))
    private void ipclassic$resetEye(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        if (ipclassic$path != null) ipclassic$path.reset();
        PortalTravel.resetPosition(playerEntity);
    }
}
