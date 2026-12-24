package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.eventhandler.Event.Result;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalTileMenus;
import micdoodle8.mods.galacticraft.api.vector.BlockVec3;
import micdoodle8.mods.galacticraft.core.blocks.GCBlocks;
import micdoodle8.mods.galacticraft.core.energy.tile.EnergyStorageTile;
import micdoodle8.mods.galacticraft.core.energy.tile.TileBaseElectricBlock;
import micdoodle8.mods.galacticraft.core.inventory.ContainerCargoLoader;
import micdoodle8.mods.galacticraft.core.inventory.ContainerCircuitFabricator;
import micdoodle8.mods.galacticraft.core.inventory.ContainerCoalGenerator;
import micdoodle8.mods.galacticraft.core.inventory.ContainerElectricFurnace;
import micdoodle8.mods.galacticraft.core.inventory.ContainerElectricIngotCompressor;
import micdoodle8.mods.galacticraft.core.inventory.ContainerEnergyStorageModule;
import micdoodle8.mods.galacticraft.core.inventory.ContainerFuelLoader;
import micdoodle8.mods.galacticraft.core.inventory.ContainerIngotCompressor;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenCollector;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenCompressor;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenDecompressor;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenDistributor;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenSealer;
import micdoodle8.mods.galacticraft.core.inventory.ContainerOxygenStorageModule;
import micdoodle8.mods.galacticraft.core.inventory.ContainerRefinery;
import micdoodle8.mods.galacticraft.core.oxygen.OxygenPressureProtocol;
import micdoodle8.mods.galacticraft.core.tile.TileEntityAdvanced;
import micdoodle8.mods.galacticraft.core.tile.TileEntityCargoLoader;
import micdoodle8.mods.galacticraft.core.tile.TileEntityCargoUnloader;
import micdoodle8.mods.galacticraft.core.tile.TileEntityCircuitFabricator;
import micdoodle8.mods.galacticraft.core.tile.TileEntityCoalGenerator;
import micdoodle8.mods.galacticraft.core.tile.TileEntityElectricFurnace;
import micdoodle8.mods.galacticraft.core.tile.TileEntityElectricIngotCompressor;
import micdoodle8.mods.galacticraft.core.tile.TileEntityEnergyStorageModule;
import micdoodle8.mods.galacticraft.core.tile.TileEntityFuelLoader;
import micdoodle8.mods.galacticraft.core.tile.TileEntityIngotCompressor;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygen;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenCollector;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenCompressor;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenDecompressor;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenDistributor;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenSealer;
import micdoodle8.mods.galacticraft.core.tile.TileEntityOxygenStorageModule;
import micdoodle8.mods.galacticraft.core.tile.TileEntityRefinery;
import micdoodle8.mods.galacticraft.core.util.RedstoneUtil;
import micdoodle8.mods.galacticraft.core.world.IChunkLoader;

public class GalacticraftMenu extends FmlMenu {

    private static final int NO_BUTTON = -1;
    private static final int ENABLE = 0;
    private static final int BUBBLE = 6;

    private record Panel<T extends TileEntityAdvanced> (Class<T> machine, Class<? extends Container> menu, int bytes,
        int button, BiConsumer<GalacticraftMenu, T> capture, BiConsumer<GalacticraftMenu, T> restore) {

        private Panel(Class<T> machine, Class<? extends Container> menu) {
            this(machine, menu, 0, NO_BUTTON, (view, tile) -> {}, (view, tile) -> {});
        }

        private void write(GalacticraftMenu view) {
            capture.accept(view, machine.cast(view.machine));
        }

        private void read(GalacticraftMenu view) {
            restore.accept(view, machine.cast(view.machine));
        }

        private boolean bound(Container container, TileEntityAdvanced tile) {
            if (!menu.isInstance(container)) return false;
            IInventory matrix = tile instanceof TileEntityElectricIngotCompressor electric
                ? electric.compressingCraftMatrix
                : tile instanceof TileEntityIngotCompressor compressor ? compressor.compressingCraftMatrix : null;
            if (matrix == null) return container.getSlot(0).inventory == tile;
            for (int i = 0; i < 9; i++) {
                if (container.getSlot(i).inventory != matrix) return false;
            }
            return container.getSlot(9).inventory == tile;
        }
    }

    private static final List<Panel<?>> PANELS = List
        .of(new Panel<>(TileEntityCargoLoader.class, ContainerCargoLoader.class, 4, ENABLE, (view, tile) -> {
            view.write(tile.outOfItems);
            view.write(tile.noTarget);
            view.write(tile.targetNoInventory);
            view.write(tile.targetFull);
        }, (view, tile) -> {
            tile.outOfItems = view.flag();
            tile.noTarget = view.flag();
            tile.targetNoInventory = view.flag();
            tile.targetFull = view.flag();
        }), new Panel<>(TileEntityCargoUnloader.class, ContainerCargoLoader.class, 3, ENABLE, (view, tile) -> {
            view.write(tile.noTarget);
            view.write(tile.targetEmpty);
            view.write(tile.targetNoInventory);
        }, (view, tile) -> {
            tile.noTarget = view.flag();
            tile.targetEmpty = view.flag();
            tile.targetNoInventory = view.flag();
        }), new Panel<>(TileEntityFuelLoader.class, ContainerFuelLoader.class, 9, ENABLE, (view, tile) -> {
            view.write(tile.correctFuel);
            view.write(tile.fuelTank);
        }, (view, tile) -> {
            tile.correctFuel = view.flag();
            view.read(tile.fuelTank);
        }), new Panel<>(TileEntityRefinery.class, ContainerRefinery.class, 20, ENABLE, (view, tile) -> {
            view.write(tile.oilTank);
            view.write(tile.fuelTank);
            view.display.putInt(tile.processTicks);
        }, (view, tile) -> {
            view.read(tile.oilTank);
            view.read(tile.fuelTank);
            tile.processTicks = view.display.getInt();
        }),
            new Panel<>(
                TileEntityOxygenSealer.class,
                ContainerOxygenSealer.class,
                17,
                ENABLE,
                GalacticraftMenu::writeSealer,
                GalacticraftMenu::readSealer),
            new Panel<>(
                TileEntityOxygenDistributor.class,
                ContainerOxygenDistributor.class,
                5,
                BUBBLE,
                (view, tile) -> {
                    view.display.putFloat(tile.bubbleSize);
                    view.write(tile.shouldRenderBubble);
                },
                (view, tile) -> {
                    tile.bubbleSize = view.display.getFloat();
                    tile.shouldRenderBubble = view.flag();
                }),
            new Panel<>(
                TileEntityOxygenCollector.class,
                ContainerOxygenCollector.class,
                4,
                NO_BUTTON,
                (view, tile) -> view.display.putFloat(tile.lastOxygenCollected),
                (view, tile) -> tile.lastOxygenCollected = view.display.getFloat()),
            new Panel<>(TileEntityOxygenStorageModule.class, ContainerOxygenStorageModule.class),
            new Panel<>(TileEntityOxygenCompressor.class, ContainerOxygenCompressor.class),
            new Panel<>(TileEntityOxygenDecompressor.class, ContainerOxygenDecompressor.class),
            new Panel<>(
                TileEntityCircuitFabricator.class,
                ContainerCircuitFabricator.class,
                4,
                NO_BUTTON,
                (view, tile) -> view.display.putInt(tile.processTicks),
                (view, tile) -> tile.processTicks = view.display.getInt()),
            new Panel<>(
                TileEntityCoalGenerator.class,
                ContainerCoalGenerator.class,
                8,
                NO_BUTTON,
                (view, tile) -> view.display.putFloat(tile.heatGJperTick)
                    .putInt(tile.itemCookTime),
                (view, tile) -> {
                    tile.heatGJperTick = view.display.getFloat();
                    tile.itemCookTime = view.display.getInt();
                }),
            new Panel<>(
                TileEntityEnergyStorageModule.class,
                ContainerEnergyStorageModule.class,
                8,
                NO_BUTTON,
                (view, tile) -> view.display.putFloat(tile.getMaxEnergyStoredGC())
                    .putFloat(tile.storage.getMaxExtract()),
                (view, tile) -> {
                    tile.storage.setCapacity(view.display.getFloat());
                    tile.storage.setMaxExtract(view.display.getFloat());
                }),
            new Panel<>(
                TileEntityIngotCompressor.class,
                ContainerIngotCompressor.class,
                12,
                NO_BUTTON,
                (view, tile) -> view.display.putInt(tile.processTicks)
                    .putInt(tile.furnaceBurnTime)
                    .putInt(tile.currentItemBurnTime),
                (view, tile) -> {
                    tile.processTicks = view.display.getInt();
                    tile.furnaceBurnTime = view.display.getInt();
                    tile.currentItemBurnTime = view.display.getInt();
                }),
            new Panel<>(
                TileEntityElectricFurnace.class,
                ContainerElectricFurnace.class,
                8,
                NO_BUTTON,
                (view, tile) -> view.display.putInt(tile.processTicks)
                    .putInt(tile.processTimeRequired),
                (view, tile) -> {
                    tile.processTicks = view.display.getInt();
                    tile.processTimeRequired = view.display.getInt();
                }),
            new Panel<>(
                TileEntityElectricIngotCompressor.class,
                ContainerElectricIngotCompressor.class,
                8,
                NO_BUTTON,
                (view, tile) -> view.display.putInt(tile.processTicks)
                    .putInt(tile.processTimeRequired),
                (view, tile) -> {
                    tile.processTicks = view.display.getInt();
                    tile.processTimeRequired = view.display.getInt();
                }));

    private final TileEntityAdvanced machine;
    private final Panel<?> panel;
    private final ByteBuffer display;
    private byte[] state;
    private boolean powered;
    private boolean blocked;
    private boolean heated;

    private GalacticraftMenu(ModContainer mod, int gui, TileEntityAdvanced machine, Panel<?> panel) {
        super(mod, gui, machine);
        this.machine = machine;
        this.panel = panel;
        int bytes = panel.bytes();
        if (machine instanceof EnergyStorageTile) bytes += Float.BYTES;
        if (machine instanceof TileBaseElectricBlock) bytes += Integer.BYTES + 3;
        if (machine instanceof TileEntityOxygen) bytes += 3 * Float.BYTES;
        display = ByteBuffer.allocate(bytes);
    }

    private static Panel<?> panel(TileEntity tile) {
        if (tile instanceof TileEntityAdvanced) {
            for (var entry : PANELS) {
                if (entry.machine()
                    .isInstance(tile)) return entry;
            }
        }
        return null;
    }

    protected static boolean supports(TileEntity tile) {
        return panel(tile) != null;
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        var panel = panel(tile);
        if (panel == null) return new FmlMenu(mod, gui, tile);
        return gui == -1 ? new GalacticraftMenu(mod, gui, (TileEntityAdvanced) tile, panel) : null;
    }

    public static boolean accepts(Container menu) {
        for (var panel : PANELS) {
            if (panel.menu()
                .isInstance(menu)) return true;
        }
        return PortalTileMenus.active(menu, SolarMenu.class) || Mods.astroDockMenus() && isolatedController(menu);
    }

    @Optional.Method(modid = Mods.Id.GALACTICRAFT_PLANETS)
    private static boolean isolatedController(Container menu) {
        return PortalTileMenus.active(menu, AstroDockMenu.class) || PortalTileMenus.active(menu, TelepadMenu.class);
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return panel.bound(menu, machine) ? super.owner(menu, player) : null;
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    private void write(boolean flag) {
        display.put((byte) (flag ? 1 : 0));
    }

    private boolean flag() {
        return display.get() != 0;
    }

    private void write(FluidTank tank) {
        var stack = tank.getFluid();
        display.putInt(stack == null ? -1 : FluidRegistry.getFluidID(stack.getFluid()))
            .putInt(tank.getFluidAmount());
    }

    private void read(FluidTank tank) {
        var fluid = FluidRegistry.getFluid(display.getInt());
        int amount = display.getInt();
        var stack = tank.getFluid();
        if (fluid == null || amount == 0) tank.setFluid(null);
        else if (stack != null && stack.getFluid() == fluid) stack.amount = amount;
        else tank.setFluid(new FluidStack(fluid, amount));
    }

    private void writeSealer(TileEntityOxygenSealer sealer) {
        display.putFloat(sealer.storage.getMaxExtract())
            .putInt(sealer.stopSealThreadCooldown)
            .putInt(sealer.threadCooldownTotal);
        write(sealer.active);
        write(sealer.sealed);
        write(sealer.calculatingSealed);
        var world = sealer.getWorldObj();
        int x = sealer.xCoord, y = sealer.yCoord + 1, z = sealer.zCoord;
        var above = world.getBlock(x, y, z);
        write(
            !above.isAir(world, x, y, z)
                && !OxygenPressureProtocol.canBlockPassAir(world, above, new BlockVec3(x, y, z), 1));
        write(
            (above == GCBlocks.breatheableAir || above == GCBlocks.brightBreatheableAir)
                && world.getBlockMetadata(x, y, z) == 1);
    }

    private void readSealer(TileEntityOxygenSealer sealer) {
        sealer.storage.setMaxExtract(display.getFloat());
        sealer.stopSealThreadCooldown = display.getInt();
        sealer.threadCooldownTotal = display.getInt();
        sealer.active = flag();
        sealer.sealed = flag();
        sealer.calculatingSealed = flag();
        blocked = flag();
        heated = flag();
    }

    @Override
    public byte[] describe(TileEntity tile) {
        display.clear();
        if (machine instanceof EnergyStorageTile source) display.putFloat(source.getEnergyStoredGC());
        if (machine instanceof TileBaseElectricBlock electric) {
            display.putInt(electric.disableCooldown);
            write(electric.getDisabled(0));
            write(electric.hasEnoughEnergyToRun);
            write(
                !electric.noRedstoneControl && RedstoneUtil
                    .isBlockReceivingRedstone(tile.getWorldObj(), tile.xCoord, tile.yCoord, tile.zCoord));
        }
        if (machine instanceof TileEntityOxygen oxygen) {
            display.putFloat(oxygen.getOxygenStored())
                .putFloat(oxygen.getMaxOxygenStored())
                .putFloat(oxygen.oxygenPerTick);
        }
        panel.write(this);
        if (!Arrays.equals(state, display.array())) state = display.array()
            .clone();
        return state;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (tile != machine || state.length != display.capacity())
            throw new IllegalArgumentException("Invalid machine display");
        display.clear();
        display.put(state);
        display.flip();
        float energy = machine instanceof EnergyStorageTile ? display.getFloat() : 0;
        if (machine instanceof TileBaseElectricBlock electric) {
            electric.disableCooldown = display.getInt();
            electric.disabled = flag();
            electric.hasEnoughEnergyToRun = flag();
            powered = flag();
        }
        if (machine instanceof TileEntityOxygen oxygen) {
            oxygen.storedOxygen = display.getFloat();
            oxygen.maxOxygen = display.getFloat();
            oxygen.oxygenPerTick = display.getFloat();
        }
        panel.read(this);
        if (machine instanceof EnergyStorageTile source) source.storage.setEnergyStored(energy);
    }

    public boolean powered() {
        return powered;
    }

    public boolean blocked() {
        return blocked;
    }

    public boolean heated() {
        return heated;
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        var target = PortalContainerSession.currentTarget();
        return tile == machine && tile instanceof TileBaseElectricBlock electric
            && target != null
            && target.player() == player
            && target.tile() == tile
            && key == panel.button()
            && key != NO_BUTTON
            && (value == 0 || value == 1)
            && text.isEmpty()
            && change(target, electric, panel, value == 1);
    }

    public static void request(Target target, List<Object> data) {
        if (data.size() == 4 && data.get(0) instanceof Integer x
            && data.get(1) instanceof Integer y
            && data.get(2) instanceof Integer z
            && Integer.valueOf(0)
                .equals(data.get(3))
            && target.atBlock(x, y, z)
            && target.tile() instanceof TileBaseElectricBlock tile) {
            var panel = panel(tile);
            if (panel != null && panel.button() == ENABLE && change(target, tile, panel, !tile.getDisabled(0)))
                tile.markDirty();
        }
    }

    private static boolean enabled(EntityPlayerMP player, TileBaseElectricBlock tile, Panel<?> panel, boolean value) {
        if (!panel.bound(player.openContainer, tile) || tile instanceof IChunkLoader owner && !player.getGameProfile()
            .getName()
            .equals(owner.getOwnerName())) return false;
        if (panel.button() == BUBBLE)
            return tile instanceof TileEntityOxygenDistributor distributor && distributor.shouldRenderBubble != value;
        return panel.button() == ENABLE && tile.disableCooldown == 0
            && tile.getDisabled(0) != value
            && (!(tile instanceof TileEntityFuelLoader fuel) || fuel.fuelTank.getFluidAmount() > 0);
    }

    private static boolean change(Target target, TileBaseElectricBlock tile, Panel<?> panel, boolean value) {
        var player = target.player();
        var menu = player.openContainer;
        if (!enabled(player, tile, panel, value)) return false;
        var event = ForgeEventFactory.onPlayerInteract(
            player,
            Action.RIGHT_CLICK_BLOCK,
            tile.xCoord,
            tile.yCoord,
            tile.zCoord,
            target.hit().sideHit,
            target.world());
        if (event.isCanceled() || event.useBlock == Result.DENY
            || PortalContainerSession.currentTarget() != target
            || !target.routeOpen()
            || player.openContainer != menu
            || !tile.isUseableByPlayer(player)
            || !PortalTileMenus.validate(menu, player)
            || !enabled(player, tile, panel, value)) return false;
        if (tile instanceof TileEntityOxygenDistributor distributor) {
            distributor.setBubbleVisible(value);
            return distributor.shouldRenderBubble == value;
        }
        tile.setDisabled(0, value);
        return tile.getDisabled(0) == value;
    }
}
