package dev.immersiveportals.classic.travel;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.material.Material;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalFallingBlocks {

    public interface State {

        public boolean ipclassic$broken();

        public void ipclassic$crossed();

        public void ipclassic$restoreBody(float width, float height, float offset);
    }

    private PortalFallingBlocks() {}

    public static boolean movable(EntityFallingBlock entity) {
        var block = entity.func_145805_f();
        return entity instanceof State state && !state.ipclassic$broken()
            && entity.field_145812_b > 0
            && entity.field_145810_d == null
            && block != null
            && block.getMaterial() != Material.air
            && !block.hasTileEntity(entity.field_145814_a);
    }

    public static boolean copy(EntityFallingBlock source, EntityFallingBlock target) {
        if (!(target instanceof State state)) return false;
        // The native empty constructor leaves a different size from a falling block spawned in the world.
        state.ipclassic$restoreBody(source.width, source.height, source.yOffset);
        target.field_145812_b = source.field_145812_b;
        target.field_145814_a = source.field_145814_a;
        target.field_145813_c = source.field_145813_c;
        return matches(source, target);
    }

    public static boolean matches(EntityFallingBlock source, EntityFallingBlock target) {
        return movable(source) && movable(target)
            && source.func_145805_f() == target.func_145805_f()
            && source.field_145814_a == target.field_145814_a
            && source.field_145812_b == target.field_145812_b
            && source.field_145813_c == target.field_145813_c
            && source.width == target.width
            && source.height == target.height
            && source.yOffset == target.yOffset;
    }

    public static boolean crossing(EntityFallingBlock entity, WorldServer target, Vec3D position) {
        if (!(entity.worldObj instanceof WorldServer source) || !movable(entity)) return false;
        int x = MathHelper.floor_double(entity.posX), z = MathHelper.floor_double(entity.posZ);
        int tx = MathHelper.floor_double(position.x()), ty = MathHelper.floor_double(position.y());
        int tz = MathHelper.floor_double(position.z());
        return Protection.allowLink(source, x, z, target, tx, tz) && editable(target, tx, ty, tz, actor(target));
    }

    private static FakePlayer actor(WorldServer world) {
        var name = "ipclassic:falling:" + world.provider.dimensionId;
        return FakePlayerFactory.get(
            world,
            new GameProfile(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), "[PortalFalling]"));
    }

    private static boolean editable(WorldServer world, int x, int y, int z, FakePlayer actor) {
        return actor.worldObj == world && actor.dimension == world.provider.dimensionId
            && DimensionManager.getWorld(actor.dimension) == world
            && world.blockExists(x, y, z)
            && !world.captureBlockSnapshots
            && !world.restoringBlockSnapshots
            && Protection.allowFrame(world, x, z)
            && !world.func_73046_m()
                .isBlockProtected(world, x, y, z, actor)
            && world.canMineBlock(actor, x, y, z);
    }

    /**
     * Native falling logic has already checked placement and will perform its usual drop on refusal.
     */
    public static boolean land(WorldServer world, int x, int y, int z, Block block, int metadata) {
        var actor = actor(world);
        if (y <= 0 || !editable(world, x, y, z, actor)
            || block.hasTileEntity(metadata)
            || !world.checkChunksExist(x - 1, y, z - 1, x + 1, y, z + 1)) return false;
        var old = world.getBlock(x, y, z);
        int before = world.getBlockMetadata(x, y, z);
        if (old.hasTileEntity(before) || world.getTileEntity(x, y, z) != null) return false;
        var snapshot = new BlockSnapshot(world, x, y, z, old, before) {

            @Override
            public Block getCurrentBlock() {
                return block;
            }
        };
        return !ForgeEventFactory.onPlayerBlockPlace(actor, snapshot, ForgeDirection.UP)
            .isCanceled() && editable(world, x, y, z, actor)
            && world.getBlock(x, y, z) == old
            && world.getBlockMetadata(x, y, z) == before
            && world.getTileEntity(x, y, z) == null
            && !BlockFalling.func_149831_e(world, x, y - 1, z)
            && world.canPlaceEntityOnSide(block, x, y, z, true, ForgeDirection.UP.ordinal(), null, null);
    }
}
