package dev.immersiveportals.classic.compat;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;

import org.jetbrains.annotations.NotNull;

import com.cleanroommc.modularui.api.IGuiHolder;
import com.cleanroommc.modularui.api.UIFactory;
import com.cleanroommc.modularui.factory.AbstractUIFactory;
import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.GuiFactories;
import com.cleanroommc.modularui.factory.GuiManager;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.factory.SidedPosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;

public class PortalTileFactory extends AbstractUIFactory<PosGuiData> implements ModularMenus.Factory {

    private static final PortalTileFactory INSTANCE = new PortalTileFactory();

    private PortalTileFactory() {
        super(ImmersivePortals.MOD_ID + ":tile");
    }

    protected static void install() {
        if (MachineMenus.GuardedSync.class.isAssignableFrom(ModularSyncManager.class))
            GuiManager.registerFactory(INSTANCE);
    }

    public static boolean selected(EntityPlayerMP player, TileEntity tile) {
        if (!(tile instanceof IGuiHolder<?>) || player instanceof FakePlayer
            || player.openContainer != player.inventoryContainer
            || !PortalInteraction.remote(player)
            || !PortalInteraction.menuInput(player)) return false;
        var target = PortalContainerSession.currentTarget();
        return target != null && target.player() == player
            && target.tile() == tile
            && target.world() == tile.getWorldObj()
            && target.currentBlock(false);
    }

    /*
     * Only the original block callback chooses the factory and side. Preserve its native panel and sync handlers.
     */
    public static void open(UIFactory<?> factory, GuiData data, EntityPlayerMP player) {
        if (!(data instanceof PosGuiData position) || data.getPlayer() != player) return;
        var target = PortalContainerSession.currentTarget();
        if (target == null || !target.atBlock(position.getX(), position.getY(), position.getZ())
            || !selected(player, target.tile())) return;
        ForgeDirection side = null;
        if (factory == GuiFactories.sidedTileEntity() && data.getClass() == SidedPosGuiData.class) {
            side = ((SidedPosGuiData) data).getSide();
            if (side == ForgeDirection.UNKNOWN || side.ordinal() != target.hit().sideHit) return;
        } else if (factory != GuiFactories.tileEntity() || data.getClass() != PosGuiData.class) return;
        var address = target.menuTile();
        if (address != null)
            GuiManager.open(INSTANCE, new Binding(player, target.tile(), address, 0).position(side), player);
    }

    @Override
    public boolean ipclassic$opening(EntityPlayerMP player, GuiData data) {
        return data instanceof Bound bound && selected(player, bound.ipclassic$owner())
            && bound.ipclassic$valid(player);
    }

    @Override
    public @NotNull IGuiHolder<PosGuiData> getGuiHolder(PosGuiData data) {
        if (data instanceof Bound bound && bound.ipclassic$valid(data.getPlayer()))
            return castGuiHolder(bound.ipclassic$owner());
        throw new IllegalStateException("The selected ModularUI tile changed");
    }

    @Override
    public boolean canInteractWith(EntityPlayer player, PosGuiData data) {
        if (!(data instanceof Bound bound) || !bound.ipclassic$current(player)) return false;
        return data instanceof SidedPosGuiData sided ? GuiFactories.sidedTileEntity()
            .canInteractWith(player, sided)
            : GuiFactories.tileEntity()
                .canInteractWith(player, data);
    }

    @Override
    public void writeGuiData(PosGuiData data, PacketBuffer buffer) {
        var binding = ((Bound) data).binding();
        binding.address.write(buffer);
        buffer.writeByte(
            data instanceof SidedPosGuiData sided ? sided.getSide()
                .ordinal() : -1);
        buffer.writeLong(binding.layout);
    }

    @Override
    public @NotNull PosGuiData readGuiData(EntityPlayer player, PacketBuffer buffer) {
        var context = PortalContext.current(player);
        if (!player.worldObj.isRemote || context == null || !(context.tile() instanceof IGuiHolder<?>))
            throw new IllegalStateException("Expected a pending ModularUI tile click");
        var address = MenuTile.read(buffer);
        if (buffer.readableBytes() != 1 + Long.BYTES || !address.matches(context.world(), context.tile()))
            throw new IllegalArgumentException("Invalid remote ModularUI tile descriptor");
        int side = buffer.readByte();
        if (side != -1 && (side < 0 || side >= 6 || side != context.hit().sideHit))
            throw new IllegalArgumentException("Unexpected remote ModularUI tile side");
        return new Binding(player, context.tile(), address, buffer.readLong())
            .position(side < 0 ? null : ForgeDirection.getOrientation(side));
    }

    private static class Binding {

        private final Thread thread = Thread.currentThread();
        private final EntityPlayer player;
        private final TileEntity tile;
        private final MenuTile address;
        private long layout;

        private Binding(EntityPlayer player, TileEntity tile, MenuTile address, long layout) {
            this.player = player;
            this.tile = tile;
            this.address = address;
            this.layout = layout;
        }

        private PosGuiData position(ForgeDirection side) {
            return side == null ? new Position(this) : new Sided(this, side);
        }
    }

    private interface Bound extends ModularMenus.Remote {

        Binding binding();

        @Override
        default TileEntity ipclassic$owner() {
            return binding().tile;
        }

        @Override
        default boolean ipclassic$current(EntityPlayer player) {
            var link = binding();
            return link.player == player && link.thread == Thread.currentThread();
        }

        @Override
        default boolean ipclassic$valid(EntityPlayer player) {
            var link = binding();
            var world = link.tile.getWorldObj();
            var address = link.address;
            if (!ipclassic$current(player) || !address.matches(world, link.tile)) return false;
            return world.isRemote || player instanceof EntityPlayerMP server && world instanceof WorldServer destination
                && Protection.allowUse(server, destination, address.x(), address.y(), address.z())
                && Protection.allowEdit(server, destination, address.x(), address.y(), address.z())
                && Protection.allowItem(server, destination, address.x(), address.z())
                && (!(link.tile instanceof IInventory inv) || inv.isUseableByPlayer(server));
        }

        @Override
        default void ipclassic$layout(ModularContainer menu) {
            long layout = ModularMenus.layout(menu);
            var link = binding();
            if (link.tile.getWorldObj().isRemote && layout != link.layout)
                throw new IllegalStateException("Different remote ModularUI slot or widget layout");
            link.layout = layout;
        }
    }

    private static class Position extends PosGuiData implements Bound {

        private final Binding binding;

        private Position(Binding binding) {
            super(binding.player, binding.address.x(), binding.address.y(), binding.address.z());
            this.binding = binding;
        }

        @Override
        public Binding binding() {
            return binding;
        }
    }

    private static class Sided extends SidedPosGuiData implements Bound {

        private final Binding binding;

        private Sided(Binding binding, ForgeDirection side) {
            super(binding.player, binding.address.x(), binding.address.y(), binding.address.z(), side);
            this.binding = binding;
        }

        @Override
        public Binding binding() {
            return binding;
        }
    }
}
