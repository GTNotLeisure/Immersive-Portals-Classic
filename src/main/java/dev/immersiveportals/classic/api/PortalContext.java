package dev.immersiveportals.classic.api;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;

public record PortalContext(EntityPlayer player, World source, World world, PortalRay ray, MovingObjectPosition hit,
    TileEntity tile, Vec3D eye, Vec3D look, Warp transform) {

    public PortalContext {
        hit = PortalRay.copyHit(hit);
    }

    @Override
    public MovingObjectPosition hit() {
        return PortalRay.copyHit(hit);
    }

    public static PortalContext current(EntityPlayer player) {
        if (player == null || player.worldObj == null) return null;
        if (player.worldObj.isRemote) return client(player);
        return player instanceof EntityPlayerMP server ? PortalInteraction.context(server) : null;
    }

    @SideOnly(Side.CLIENT)
    private static PortalContext client(EntityPlayer player) {
        return PortalTargets.current(player);
    }

    public static PortalContext project(EntityPlayer player, World world, PortalRay ray, MovingObjectPosition hit,
        TileEntity tile, Vec3D sourceEye, Vec3D sourceLook) {
        var transform = ray.transform();
        return new PortalContext(
            player,
            player.worldObj,
            world,
            ray,
            hit,
            tile,
            transform.applyPoint(sourceEye),
            transform.applyDirection(sourceLook)
                .normalized(),
            transform);
    }

    public float yaw() {
        return (float) LookAngles.yawOf(look, player.rotationYaw);
    }

    public float pitch() {
        return (float) LookAngles.pitchOf(look);
    }

    public Vec3D position() {
        double offset = player.getEyeHeight() - (source.isRemote ? player.getDefaultEyeHeight() : 0);
        return eye.add(0, -offset, 0);
    }

    public boolean atBlock(int x, int y, int z) {
        return hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK && hit.blockX == x
            && hit.blockY == y
            && hit.blockZ == z;
    }

    public boolean atEntity(Entity target) {
        return target != null && target == hit.entityHit && target.worldObj == world;
    }
}
