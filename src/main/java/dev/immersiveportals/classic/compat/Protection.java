package dev.immersiveportals.classic.compat;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import serverutils.ServerUtilitiesConfig;
import serverutils.ServerUtilitiesPermissions;
import serverutils.data.ClaimedChunks;
import serverutils.data.ServerUtilitiesUniverseData;
import serverutils.lib.math.ChunkDimPos;

public class Protection {

    private Protection() {}

    private static class Support {

        private static final boolean INSTALLED = Mods.ServerUtilities.isModLoaded();
        private static volatile boolean compatible = INSTALLED && Mods.serverClaims();

        static {
            if (INSTALLED && !compatible) {
                ImmersivePortals.LOG
                    .warn("Unsupported ServerUtilities version. Portal actions requiring claim checks are disabled.");
            }
        }

        private static boolean unavailable(LinkageError failure) {
            if (compatible) {
                compatible = false;
                ImmersivePortals.LOG
                    .warn("ServerUtilities claim checks are unavailable. Denying portal actions.", failure);
            }
            return false;
        }
    }

    public static boolean allowFrame(WorldServer world, int x, int z) {
        try {
            return !Support.INSTALLED || Support.compatible && Claims.allowFrame(world, x, z);
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    /**
     * Automation must stay within one protected team or between two unclaimed chunks.
     */
    public static boolean allowLink(WorldServer from, int x, int z, WorldServer to, int tx, int tz) {
        try {
            return !Support.INSTALLED || Support.compatible && Claims.allowLink(from, x, z, to, tx, tz);
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    public static boolean allowUse(EntityPlayerMP player, WorldServer world, int x, int y, int z) {
        if (world.func_73046_m()
            .isBlockProtected(world, x, y, z, player)) return false;
        try {
            return !Support.INSTALLED || Support.compatible && Claims.allowUse(player, world, x, y, z);
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    public static boolean allowEdit(EntityPlayerMP player, WorldServer world, int x, int y, int z) {
        if (world.func_73046_m()
            .isBlockProtected(world, x, y, z, player)) return false;
        try {
            return !Support.INSTALLED || Support.compatible && Claims.allowEdit(player, world, x, y, z);
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    public static boolean allowItem(EntityPlayerMP player, WorldServer world, int x, int z) {
        return allowItem(player, world, x, z, player.getHeldItem());
    }

    /**
     * Checks claim item-use permission for an explicit stack, used when a projectile
     * lands after its owner has already switched hotbar slots.
     */
    public static boolean allowItem(EntityPlayerMP player, WorldServer world, int x, int z, ItemStack stack) {
        try {
            return !Support.INSTALLED
                || Support.compatible && (stack == null || Claims.allowItem(player, world, x, z, stack));
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    public static boolean allowEntity(EntityPlayerMP player, Entity target) {
        try {
            return !Support.INSTALLED || Support.compatible && Claims.allowEntity(player, target);
        } catch (LinkageError failure) {
            return Support.unavailable(failure);
        }
    }

    private static class Claims {

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowFrame(WorldServer world, int x, int z) {
            return !ClaimedChunks.isActive() || !ServerUtilitiesConfig.teams.grief_protection
                || ClaimedChunks.instance.getChunk(new ChunkDimPos(x >> 4, z >> 4, world.provider.dimensionId)) == null;
        }

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowLink(WorldServer from, int x, int z, WorldServer to, int tx, int tz) {
            if (!ClaimedChunks.isActive()
                || !ServerUtilitiesConfig.teams.grief_protection && !ServerUtilitiesConfig.teams.interaction_protection)
                return true;
            var claims = ClaimedChunks.instance;
            var a = claims.getChunk(new ChunkDimPos(x >> 4, z >> 4, from.provider.dimensionId));
            var b = claims.getChunk(new ChunkDimPos(tx >> 4, tz >> 4, to.provider.dimensionId));
            return a == null ? b == null : b != null && a.getTeam() == b.getTeam();
        }

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowUse(EntityPlayerMP player, WorldServer world, int x, int y, int z) {
            if (!ClaimedChunks.isActive() || !ServerUtilitiesConfig.teams.interaction_protection) return true;
            var claims = ClaimedChunks.instance;
            var chunk = claims.getChunk(new ChunkDimPos(x >> 4, z >> 4, world.provider.dimensionId));
            return chunk == null
                || ServerUtilitiesPermissions.hasBlockInteractionPermission(player, world.getBlock(x, y, z))
                || chunk.getTeam()
                    .hasStatus(
                        claims.universe.getPlayer(player),
                        chunk.getData()
                            .getInteractWithBlocksStatus());
        }

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowEdit(EntityPlayerMP player, WorldServer world, int x, int y, int z) {
            if (!ClaimedChunks.isActive() || !ServerUtilitiesConfig.teams.grief_protection) return true;
            var claims = ClaimedChunks.instance;
            var chunk = claims.getChunk(new ChunkDimPos(x >> 4, z >> 4, world.provider.dimensionId));
            return chunk == null
                || ServerUtilitiesPermissions.hasBlockEditingPermission(player, world.getBlock(x, y, z))
                || chunk.getTeam()
                    .hasStatus(
                        claims.universe.getPlayer(player),
                        chunk.getData()
                            .getEditBlocksStatus());
        }

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowItem(EntityPlayerMP player, WorldServer world, int x, int z, ItemStack stack) {
            if (ServerUtilitiesConfig.world.isItemRightClickDisabled(stack)) return false;
            if (!ClaimedChunks.isActive() || !ServerUtilitiesConfig.teams.grief_protection) return true;
            var claims = ClaimedChunks.instance;
            var chunk = claims.getChunk(new ChunkDimPos(x >> 4, z >> 4, world.provider.dimensionId));
            return chunk == null || ServerUtilitiesPermissions.hasItemUsePermission(player, stack.getItem())
                || chunk.getTeam()
                    .hasStatus(
                        claims.universe.getPlayer(player),
                        chunk.getData()
                            .getUseItemsStatus());
        }

        @Optional.Method(modid = Mods.Id.SERVER_UTILITIES)
        private static boolean allowEntity(EntityPlayerMP player, Entity entity) {
            if (!ClaimedChunks.isActive()) return true;
            if (entity instanceof EntityPlayer && ServerUtilitiesConfig.world.safe_spawn
                && entity.dimension == 0
                && ServerUtilitiesUniverseData
                    .isInSpawn(ClaimedChunks.instance.universe.server, new ChunkDimPos(entity)))
                return false;
            return ClaimedChunks.canAttackEntity(player, entity);
        }
    }
}
