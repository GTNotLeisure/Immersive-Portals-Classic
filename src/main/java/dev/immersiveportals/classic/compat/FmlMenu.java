package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.network.Packet;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityCommandBlock;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.RemoteTiles;
import dev.immersiveportals.classic.mixins.early.AccessorPortalGuiHandlers;
import dev.immersiveportals.classic.net.TileDescriptions.Entry;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import dev.immersiveportals.classic.server.PortalTileMenus;

public class FmlMenu implements TileMenuAdapter {

    public static class Display extends Container {

        @Override
        public boolean canInteractWith(EntityPlayer player) {
            return inventorySlots.isEmpty();
        }
    }

    private final ModContainer mod;
    protected final int gui;
    private final boolean delegated;
    protected final TileEntity target;

    protected FmlMenu(ModContainer mod, int gui, TileEntity target) {
        this(mod, gui, target, false);
    }

    private FmlMenu(ModContainer mod, int gui, TileEntity target, boolean delegated) {
        this.mod = mod;
        this.gui = gui;
        this.target = target;
        this.delegated = delegated;
    }

    private static ModContainer ownerMod(Block block) {
        if (block == null || StorageInteractions.barrel(block)) return null;
        var id = GameRegistry.findUniqueIdentifierFor(block);
        if (id == null || id.modId.equals("minecraft")
            || id.modId.equals(Mods.Id.GREG_TECH)
            || id.modId.equals(Mods.Id.AE2)) return null;
        if (id.modId.equals(Mods.Id.ENDER_IO))
            return Mods.enderMenus() && ConduitMenu.bundle(block) ? Mods.EnderIO.container() : null;
        return Loader.instance()
            .getIndexedModList()
            .get(id.modId);
    }

    public static ModContainer provider(Block block) {
        var owner = ownerMod(block);
        return hasHandler(owner) ? owner : null;
    }

    private static boolean hasHandler(ModContainer owner) {
        return owner != null && (Object) NetworkRegistry.INSTANCE instanceof AccessorPortalGuiHandlers handlers
            && handlers.ipclassic$guiHandlers()
                .containsKey(owner);
    }

    public static boolean canActivate(Block block, TileEntity tile) {
        /*
         * Server-side switches and tools can work without a GUI. Check the handler only when a window opens.
         */
        return tile != null && tile.getBlockType() == block && ownerMod(block) != null;
    }

    public static boolean needsLayout(Object mod, int gui, TileEntity tile) {
        if (Mods.enderMenus() && tile != null
            && mod == Mods.EnderIO.container()
                .getMod()
            && ConduitMenu.bundle(tile.getBlockType())) return true;
        if (ControllerMenus.find(mod, tile) != null) return true;
        var galacticraft = Mods.Galacticraft.container();
        if (galacticraft != null && galacticraft.getMod() == mod
            && gui == -1
            && Mods.loaderMenus()
            && galacticraftMachine(tile)) return true;
        var tinkers = Mods.TinkersConstruct.container();
        return tinkers != null && tinkers.getMod() == mod && Mods.craftingStationMenus() && station(gui, tile);
    }

    @Optional.Method(modid = Mods.Id.GALACTICRAFT)
    private static boolean galacticraftMachine(TileEntity tile) {
        return GalacticraftMenu.supports(tile);
    }

    public static FmlMenu controller(ModContainer mod, int gui, TileEntity part, TileEntity owner) {
        if (mod == null || part == null
            || owner == null
            || mod != provider(part.getBlockType())
            || mod != provider(owner.getBlockType())) return null;
        var factory = ControllerMenus.find(mod.getMod(), part);
        return factory == null ? null : factory.create(mod, gui, part, owner);
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    private static boolean station(int gui, TileEntity tile) {
        return CraftingStationMenu.supports(gui, tile);
    }

    public static FmlMenu create(ModContainer mod, int gui, TileEntity tile, byte[] state) {
        if (mod != null && mod == Mods.ModularUI.container() && state.length != 0)
            return Mods.legacyMachineMenus() ? legacyMachine(gui, tile, state) : null;
        return create(mod, gui, tile, 0, state);
    }

    public static int blockY(Object mod, int gui, TileEntity tile, int y) {
        var owner = Mods.OpenComputers.container();
        return owner != null && owner.getMod() == mod ? rackBlockY(gui, tile, y) : y;
    }

    @Optional.Method(modid = Mods.Id.OPEN_COMPUTERS)
    private static int rackBlockY(int gui, TileEntity tile, int y) {
        return RackMenu.blockY(gui, tile, y);
    }

    @Optional.Method(modid = Mods.Id.LEGACY_MODULAR_UI)
    private static FmlMenu legacyMachine(int gui, TileEntity tile, byte[] state) {
        return LegacyMachineMenu.client(gui, tile, state);
    }

    public static FmlMenu create(ModContainer mod, int gui, TileEntity tile) {
        return tile == null ? null : create(mod, gui, tile, tile.yCoord);
    }

    public static FmlMenu create(ModContainer mod, int gui, TileEntity tile, int y) {
        return create(mod, gui, tile, y, null);
    }

    private static FmlMenu create(ModContainer mod, int gui, TileEntity tile, int y, byte[] state) {
        if (mod == null || tile == null || tile.isInvalid() || tile instanceof TileEntityCommandBlock) return null;
        if (mod == Mods.ModularUI.container()) {
            return Mods.legacyTileMenus() && ownerMod(tile.getBlockType()) != null ? legacyTile(gui, tile) : null;
        }
        var owner = ownerMod(tile.getBlockType());
        if (owner == null || !hasHandler(mod)) return null;
        if (owner != mod) {
            if (!(tile instanceof IInventory) || mod == Mods.GregTech.container()
                || mod == Mods.AppliedEnergistics.container()
                || mod == Mods.EnderIO.container()) return null;
            return new FmlMenu(mod, gui, tile, true);
        }
        var factory = ControllerMenus.find(mod.getMod(), tile);
        if (factory != null) return factory.create(mod, gui, tile, tile);
        if (mod == Mods.EnderIO.container()) return Mods.enderMenus() ? conduit(mod, gui, tile) : null;
        if (mod == Mods.OpenComputers.container()) return computer(mod, gui, tile, y, state);
        if (mod == Mods.TinkersConstruct.container() && Mods.craftingStationMenus()) return station(mod, gui, tile);
        if (mod == Mods.GTPlusPlus.container() && Mods.flaskMenus()) return flask(mod, gui, tile);
        if (mod == Mods.Galacticraft.container() && Mods.loaderMenus()) return loader(mod, gui, tile);
        if (mod == Mods.DraconicEvolution.container() && Mods.draconicMenus()) return draconic(mod, gui, tile);
        if (mod == Mods.Forestry.container() && Mods.forestryMenus()) return forestry(mod, gui, tile);
        if (mod == Mods.StorageDrawers.container() && StorageInteractions.storage(tile.getBlockType()))
            return drawer(mod, gui, tile);
        if (buildCraft(mod)) return builder(mod, gui, tile, state);
        if (mod == Mods.SGCraft.container()) {
            return Mods.sgPortals() ? stargate(mod, gui, tile) : null;
        }
        if (mod == Mods.AE2FC.container()) {
            return Mods.aeSupported() && Mods.AE2FC.isVersion("1.6.0-gtnh") ? fluidMenu(mod, gui, tile) : null;
        }
        return new FmlMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.OPEN_COMPUTERS)
    private static FmlMenu computer(ModContainer mod, int gui, TileEntity tile, int y, byte[] state) {
        return RackMenu.createMenu(mod, gui, tile, y, state);
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    private static FmlMenu station(ModContainer mod, int gui, TileEntity tile) {
        return CraftingStationMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.GT_PLUS_PLUS)
    private static FmlMenu flask(ModContainer mod, int gui, TileEntity tile) {
        return FlaskMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.GALACTICRAFT)
    private static FmlMenu loader(ModContainer mod, int gui, TileEntity tile) {
        return GalacticraftMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.DRACONIC_EVOLUTION)
    private static FmlMenu draconic(ModContainer mod, int gui, TileEntity tile) {
        return DraconicMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.FORESTRY)
    private static FmlMenu forestry(ModContainer mod, int gui, TileEntity tile) {
        return ForestryTradeMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.STORAGE_DRAWERS)
    private static FmlMenu drawer(ModContainer mod, int gui, TileEntity tile) {
        return DrawerMenu.createMenu(mod, gui, tile);
    }

    private static boolean buildCraft(ModContainer mod) {
        return mod != null && Mods.buildCraftMenus()
            && (mod == Mods.BuildCraftFactory.container() || mod == Mods.BuildCraftBuilders.container()
                || mod == Mods.BuildCraftTransport.container());
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_CORE)
    private static FmlMenu builder(ModContainer mod, int gui, TileEntity tile, byte[] state) {
        return mod == Mods.BuildCraftTransport.container() ? pipeMenu(mod, gui, tile, state)
            : BuildCraftMenu.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_TRANSPORT)
    private static FmlMenu pipeMenu(ModContainer mod, int gui, TileEntity tile, byte[] state) {
        return BuildCraftPipeMenu.createMenu(mod, gui, tile, state);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static FmlMenu conduit(ModContainer mod, int gui, TileEntity tile) {
        return ConduitMenu.createMenu(mod, gui, tile);
    }

    public static Packet description(TileEntity tile) {
        if (PortalTileMenus.opening() instanceof LinkedInventoryMenu menu && menu.target == tile) return menu.layout();
        return Mods.buildCraftMenus() && buildCraft(provider(tile.getBlockType())) ? describeMachine(tile)
            : tile.getDescriptionPacket();
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_CORE)
    private static Packet describeMachine(TileEntity tile) {
        return BuildCraftState.capture(tile);
    }

    @SideOnly(Side.CLIENT)
    public static void applyDescription(TileEntity tile, Entry description) {
        if (tile.getWorldObj() instanceof MenuWorld world) LinkedInventoryMenu.restore(world, description.tag());
        if (!Mods.buildCraftMenus() || !buildCraft(provider(tile.getBlockType())) || !updateMachine(tile, description))
            RemoteTiles.apply(tile, description);
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_CORE)
    private static boolean updateMachine(TileEntity tile, Entry description) {
        return BuildCraftState.apply(tile, description);
    }

    @Optional.Method(modid = Mods.Id.LEGACY_MODULAR_UI)
    private static FmlMenu legacyTile(int gui, TileEntity tile) {
        return LegacyTileMenu.create(gui, tile);
    }

    @Optional.Method(modid = Mods.Id.AE2FC)
    private static FmlMenu fluidMenu(ModContainer mod, int gui, TileEntity tile) {
        return AeFluidMenus.createMenu(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.SGCRAFT)
    private static FmlMenu stargate(ModContainer mod, int gui, TileEntity tile) {
        return SgMenus.createMenu(mod, gui, tile);
    }

    public Container clientOnlyContainer() {
        return null;
    }

    public boolean sendDescription() {
        return true;
    }

    @Override
    public ModContainer mod() {
        return mod;
    }

    @Override
    public int guiId(Block block) {
        return block == target.getBlockType() ? gui : -1;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        return tile == target && !tile.isInvalid() && block == target.getBlockType();
    }

    @Override
    public boolean usable(EntityPlayerMP player, TileEntity tile) {
        return !(tile instanceof IInventory inventory) || inventory.isUseableByPlayer(player);
    }

    @Override
    public TileEntity owner(Container menu) {
        return null;
    }

    protected boolean owns(IInventory inventory) {
        return inventory == target;
    }

    protected boolean linked(Slot slot) {
        return false;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        if (menu == null || player == null || menu == player.inventoryContainer) return null;
        if (Mods.aeSupported() && !matchesAe(menu, player, target)) return null;
        IInventory checked = null;
        boolean bound = !delegated;
        for (Object entry : menu.inventorySlots) {
            if (!(entry instanceof Slot slot)) return null;
            if (slot.inventory instanceof InventoryPlayer inventory && inventory != player.inventory) return null;
            if (slot.inventory instanceof TileEntity tile && tile != target && !linked(slot)) return null;
            if (slot.inventory == target) bound = true;
            if (player instanceof EntityPlayerMP && slot.inventory != null
                && slot.inventory != player.inventory
                && !owns(slot.inventory)
                && slot.inventory != checked) {
                if (!slot.inventory.isUseableByPlayer(player)) return null;
                checked = slot.inventory;
            }
        }
        return bound ? target : null;
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static boolean matchesAe(Container menu, EntityPlayer player, TileEntity tile) {
        return AeMenus.match(menu, player, tile);
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return tile == target && Mods.aeSupported() && slots(player, tile, payload);
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static boolean slots(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return AeMenus.handleSlots(player, tile, payload);
    }
}
