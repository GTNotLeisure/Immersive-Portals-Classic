package dev.immersiveportals.classic.compat;

import java.util.function.BooleanSupplier;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;

import org.jetbrains.annotations.NotNull;

import com.cleanroommc.modularui.api.IGuiHolder;
import com.cleanroommc.modularui.factory.AbstractUIFactory;
import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.GuiManager;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.compat.MachineMenus.Host;
import dev.immersiveportals.classic.mixins.late.AccessorMachineSettings;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.modularui2.GTGuis;
import gregtech.api.modularui2.MetaTileEntityGuiHandler;

public class PortalMachineFactory extends AbstractUIFactory<PosGuiData> implements ModularMenus.Factory {

    private static final int MACHINE_BYTES = Short.BYTES + 2;
    private static final PortalMachineFactory INSTANCE = new PortalMachineFactory();
    private static final ThreadLocal<Data> OPENING = new ThreadLocal<>();

    private PortalMachineFactory() {
        super(ImmersivePortals.MOD_ID + ":gt_recipe");
    }

    public static boolean install() {
        if (!MachineMenus.GuardedSync.class.isAssignableFrom(ModularSyncManager.class)) return false;
        GuiManager.registerFactory(INSTANCE);
        return true;
    }

    public static boolean modular(Object controller) {
        return controller instanceof AccessorMachineSettings settings
            && (GTGuis.GLOBAL_SWITCH_MUI2 && settings.ipclassic$useModular() || settings.ipclassic$forceModular());
    }

    private static boolean nativeFactory() {
        var factory = MetaTileEntityGuiHandler.INSTANCE;
        var name = factory.getFactoryName();
        return GuiManager.hasFactory(name) && GuiManager.getFactory(name) == factory;
    }

    private static Data machine(Target target) {
        var player = target.player();
        if (OPENING.get() != null || player instanceof FakePlayer || !nativeFactory()) return null;
        var address = target.menuTile();
        var covers = Mods.machineCoverMenus() ? GtMenuCovers.capture(target) : null;
        if (address == null || !MachineMenus.available(target.tile(), covers)) return null;
        try {
            var data = new Data(player, target.world(), address, (byte) 0, covers);
            return data.valid(player) ? data : null;
        } catch (IllegalArgumentException | IllegalStateException unsupported) {
            return null;
        }
    }

    public static boolean activate(Target target, BooleanSupplier nativeClick) {
        var player = target.player();
        if (!PortalInteraction.menuInput(player)) return false;
        var data = machine(target);
        if (data == null) return false;
        OPENING.set(data);
        try {
            return nativeClick.getAsBoolean();
        } finally {
            OPENING.remove();
        }
    }

    public static boolean opening(EntityPlayerMP player, IMetaTileEntity machine) {
        var data = OPENING.get();
        return data != null && data.getPlayer() == player
            && data.controller == machine
            && player.openContainer == player.inventoryContainer
            && data.valid(player);
    }

    public static boolean opening(EntityPlayerMP player, Object factory, Object descriptor) {
        var data = OPENING.get();
        if (factory != INSTANCE || data == null || descriptor != data) return false;
        var target = PortalContainerSession.currentTarget();
        return target != null && target.player() == player
            && target.world() == data.world
            && target.tile() == data.tile
            && PortalInteraction.menuInput(player)
            && target.currentBlock(false)
            && opening(player, data.controller);
    }

    @Override
    public boolean ipclassic$opening(EntityPlayerMP player, GuiData data) {
        return opening(player, this, data);
    }

    public static void open(EntityPlayerMP player, IMetaTileEntity machine) {
        if (opening(player, machine)) GuiManager.open(INSTANCE, OPENING.get(), player);
    }

    public static boolean suppressTabs(PosGuiData data, IMetaTileEntity machine) {
        if (!(data instanceof Data remote) || remote.covers == null || remote.controller != machine) return false;
        remote.covers.suppressTabs();
        return true;
    }

    public static void checkLayout(GuiData gui, ModularContainer menu) {
        if (!(gui instanceof Data data) || data.covers == null) return;
        if (!data.covers.standard() || !data.matchesController())
            throw new IllegalStateException("Expected the standard remote machine template");
        long layout = ModularMenus.layout(menu);
        if (data.world.isRemote && !data.covers.accepts(layout))
            throw new IllegalStateException("Different remote machine synchronization layout");
        data.layout = layout;
        data.checkedLayout = true;
    }

    @Override
    public @NotNull IGuiHolder<PosGuiData> getGuiHolder(PosGuiData data) {
        if (data instanceof Data remote && remote.matchesController()) return remote.controller;
        throw new IllegalStateException("Unsupported remote machine");
    }

    @Override
    public boolean canInteractWith(EntityPlayer player, PosGuiData data) {
        return data instanceof Data remote && remote.valid(player);
    }

    @Override
    public void writeGuiData(PosGuiData data, PacketBuffer buffer) {
        var remote = (Data) data;
        remote.address.write(buffer);
        buffer.writeShort(remote.variant)
            .writeByte(remote.facing.ordinal())
            .writeByte(remote.updateData);
        if (remote.covers != null) {
            if (!remote.checkedLayout) throw new IllegalStateException("Missing machine layout");
            buffer.writeLong(remote.layout);
        }
    }

    private static MenuTile readAddress(PacketBuffer buffer) {
        var address = MenuTile.read(buffer);
        int remaining = buffer.readableBytes();
        if (remaining != MACHINE_BYTES && !(remaining == MACHINE_BYTES + Long.BYTES && Mods.machineCoverMenus()))
            throw new IllegalArgumentException("Invalid remote machine data length");
        return address;
    }

    @Override
    public @NotNull PosGuiData readGuiData(EntityPlayer player, PacketBuffer buffer) {
        if (!player.worldObj.isRemote) throw new IllegalArgumentException("Expected a server-issued menu descriptor");
        var address = readAddress(buffer);
        int variant = buffer.readUnsignedShort();
        var facing = ForgeDirection.getOrientation(buffer.readUnsignedByte());
        byte updateData = buffer.readByte();
        if (!MachineMenus.gregTech(address.block()) || variant < 1
            || variant > Short.MAX_VALUE
            || facing == ForgeDirection.UNKNOWN
            || updateData < 0) throw new IllegalArgumentException("Invalid remote machine descriptor");
        var covers = buffer.isReadable() ? GtMenuCovers.client(buffer.readLong()) : null;
        return clientData(player, address, variant, facing, updateData, covers);
    }

    @SideOnly(Side.CLIENT)
    private static Data clientData(EntityPlayer player, MenuTile address, int variant, ForgeDirection facing,
        byte updateData, GtMenuCovers covers) {
        var context = PortalContext.current(player);
        if (context == null || !(context.world() instanceof MenuWorld world) || !address.matches(world, context.tile()))
            throw new IllegalStateException("Missing remote machine click");
        var tile = world.getTileEntity(address.x(), address.y(), address.z());
        if (!(tile instanceof BaseMetaTileEntity host) || !(tile instanceof Host initializer))
            throw new IllegalStateException("Wrong remote machine tile");
        initializer.ipclassic$initialize(variant, facing);
        if (host.getMetaTileID() != variant || !host.canAccessData() || !address.matches(world, tile))
            throw new IllegalStateException("Wrong remote machine variant");
        return new Data(player, world, address, updateData, covers);
    }

    public static boolean validate(Container menu, EntityPlayerMP player) {
        return ModularMenus.validate(menu, player);
    }

    public static boolean remote(Container menu) {
        return menu instanceof ModularContainer modular && modular.getGuiData() instanceof Data;
    }

    public static boolean current(EntityPlayer player, ModularSyncManager manager) {
        return ModularMenus.current(player, manager);
    }

    public static void widget(ModularSyncManager manager, Runnable action) {
        ModularMenus.widget(manager, action);
    }

    public static boolean allowWidget(ModularContainer menu) {
        if (!ModularMenus.bound(menu) || !(menu.getPlayer() instanceof EntityPlayerMP player)) return true;
        return PortalContainerSession.tracked(menu, player) && PortalContainerSession.validateClick(player);
    }

    private static class Data extends PosGuiData implements ModularMenus.Remote {

        private final MenuTile address;
        private final World world;
        private final BaseMetaTileEntity tile;
        private final int variant;
        private final ForgeDirection facing;
        private final byte updateData;
        private final IMetaTileEntity controller;
        private final Thread thread = Thread.currentThread();
        private final GtMenuCovers covers;
        private long layout;
        private boolean checkedLayout;

        private Data(EntityPlayer player, World world, MenuTile address, byte initialData, GtMenuCovers covers) {
            super(player, address.x(), address.y(), address.z());
            this.address = address;
            this.world = world;
            this.covers = covers;
            if (!(getTileEntity() instanceof BaseMetaTileEntity host) || !host.canAccessData())
                throw new IllegalArgumentException("Invalid remote machine tile");
            tile = host;
            variant = tile.getMetaTileID();
            facing = tile.getFrontFacing();
            controller = tile.getMetaTileEntity();
            if (controller == null || controller.getBaseMetaTileEntity() != tile
                || !modular(controller)
                || !nativeFactory()
                || MetaTileEntityGuiHandler.INSTANCE.getGuiHolder(this) != controller)
                throw new IllegalArgumentException("Expected a native ModularUI machine");
            // GT reserves the high bit of the custom tile update. Progress and slots use native widget sync.
            updateData = world.isRemote ? initialData : (byte) (controller.getUpdateData() & 0x7F);
            if (controller instanceof MTEBasicMachine && updateData >= ForgeDirection.UNKNOWN.ordinal())
                throw new IllegalArgumentException("Invalid remote machine working face");
            if (world.isRemote) controller.onValueUpdate(updateData);
            if (!matchesController()) throw new IllegalArgumentException("Invalid remote machine controller");
        }

        private boolean matchesController() {
            if (!address.matches(world, tile) || !MachineMenus.available(tile, covers)
                || variant != tile.getMetaTileID()
                || facing != tile.getFrontFacing()
                || tile.getMetaTileEntity() != controller
                || controller.getBaseMetaTileEntity() != tile
                || !modular(controller)
                || !nativeFactory()
                || MetaTileEntityGuiHandler.INSTANCE.getGuiHolder(this) != controller) return false;
            // Basic machines have an independent working face. Other controllers can use this byte for live state.
            return !(controller instanceof MTEBasicMachine machine)
                || machine.mMainFacing == ForgeDirection.getOrientation(updateData)
                    && machine.getUpdateData() == updateData;
        }

        @Override
        public World getWorld() {
            return world;
        }

        @Override
        public TileEntity getTileEntity() {
            return world instanceof WorldServer server ? new Cell(server, getX(), getY(), getZ()).tile()
                : super.getTileEntity();
        }

        @Override
        public boolean ipclassic$current(EntityPlayer player) {
            return thread == Thread.currentThread() && getPlayer() == player;
        }

        @Override
        public TileEntity ipclassic$owner() {
            return tile;
        }

        @Override
        public void ipclassic$layout(ModularContainer menu) {
            checkLayout(this, menu);
        }

        @Override
        public boolean ipclassic$valid(EntityPlayer player) {
            return (!world.isRemote || !player.isSneaking() && (covers == null || checkedLayout)) && valid(player);
        }

        private boolean valid(EntityPlayer player) {
            if (getPlayer() != player || !matchesController()) return false;
            if (world.isRemote) return true;
            if (!(player instanceof EntityPlayerMP server) || !(world instanceof WorldServer destination)
                || thread != Thread.currentThread()
                || !tile.isUseableByPlayer(player)
                || !MetaTileEntityGuiHandler.INSTANCE.canInteractWith(player, this)) return false;
            return Protection.allowEdit(server, destination, address.x(), address.y(), address.z())
                && Protection.allowUse(server, destination, address.x(), address.y(), address.z())
                && Protection.allowItem(server, destination, address.x(), address.z());
        }
    }
}
