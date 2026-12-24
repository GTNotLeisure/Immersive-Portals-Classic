package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;

import com.jaquadro.minecraft.storagedrawers.StorageDrawers;
import com.jaquadro.minecraft.storagedrawers.block.BlockDrawers;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class StorageInteractions {

    private static final ThreadLocal<PortalUseEvent> CLICK = new ThreadLocal<>();
    private static boolean barrels;
    private static boolean drawers;

    private StorageInteractions() {}

    public static void register() {
        barrels = Mods.barrels();
        drawers = Mods.drawers();
        if (barrels || drawers) MinecraftForge.EVENT_BUS.register(new StorageInteractions());
    }

    protected static boolean barrel(Block block) {
        return barrels && block != null && registeredBarrel(block);
    }

    @Optional.Method(modid = Mods.Id.JABBA)
    private static boolean registeredBarrel(Block block) {
        return block == GameRegistry.findBlock(Mods.Jabba.getID(), "barrel");
    }

    public static boolean storage(Block block) {
        return barrel(block) || drawers && Drawers.supported(block);
    }

    @SubscribeEvent
    public void activate(PortalUseEvent event) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || !event.world.blockExists(event.x, event.y, event.z)) return;
        var block = event.world.getBlock(event.x, event.y, event.z);
        if (!storage(block)) return;
        var tile = event.world.getTileEntity(event.x, event.y, event.z);
        var player = event.entityPlayer;
        if (PortalInteraction.activeRay(player, tile) == null || tile.isInvalid()) return;
        if (!player.isSneaking() || player.getHeldItem() == null) event.allowServerActivation();
    }

    public static boolean canClick(Target target) {
        if (!storage(target.block())) return true;
        if (target.tile() == null || target.tile()
            .isInvalid()) return false;
        var hit = target.hit();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        var world = target.world();
        // The native handlers drop inventory overflow beside the clicked block.
        return Protection.allowUse(target.player(), world, x, y, z) && world.blockExists(x - 1, y, z)
            && world.blockExists(x + 1, y, z)
            && world.blockExists(x, y, z - 1)
            && world.blockExists(x, y, z + 1);
    }

    public static boolean extracting(Target target) {
        return drawers && Drawers.extracting(target);
    }

    public static void take(Target target, PortalUseEvent event, boolean holding) {
        if (!drawers || CLICK.get() != null || !Drawers.extracting(target)) return;
        CLICK.set(event);
        try {
            Drawers.take(target, holding);
        } finally {
            CLICK.remove();
        }
    }

    public static PortalUseEvent click(EntityPlayer player, TileEntity tile) {
        var event = CLICK.get();
        return event != null && event.entityPlayer == player && PortalInteraction.activeRay(player, tile) != null
            ? event
            : null;
    }

    private static class Drawers {

        @Optional.Method(modid = Mods.Id.STORAGE_DRAWERS)
        private static boolean supported(Block block) {
            return block instanceof BlockDrawers;
        }

        @Optional.Method(modid = Mods.Id.STORAGE_DRAWERS)
        private static boolean extracting(Target target) {
            if (!(target.block() instanceof BlockDrawers block) || !(target.tile() instanceof TileEntityDrawers tile))
                return false;
            var hit = target.hit();
            if (tile.getDirection() != hit.sideHit) return false;
            int slot = block.getDrawerSlot(
                hit.sideHit,
                tile.getRotation(),
                (float) (hit.hitVec.xCoord - hit.blockX),
                (float) (hit.hitVec.yCoord - hit.blockY),
                (float) (hit.hitVec.zCoord - hit.blockZ));
            var drawer = tile.getDrawer(slot);
            return drawer != null && !drawer.isEmpty();
        }

        @Optional.Method(modid = Mods.Id.STORAGE_DRAWERS)
        private static void take(Target target, boolean holding) {
            var hit = target.hit();
            var drawer = (TileEntityDrawers) target.tile();
            drawer.onBlockClicked(
                target.player(),
                hit.sideHit,
                (float) (hit.hitVec.xCoord - hit.blockX),
                (float) (hit.hitVec.yCoord - hit.blockY),
                (float) (hit.hitVec.zCoord - hit.blockZ),
                StorageDrawers.config.cache.invertShift,
                holding);
        }
    }
}
