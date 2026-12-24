package dev.immersiveportals.classic.compat;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.portal.InventoryMenuAdapter;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalTileMenus;
import ganymedes01.etfuturum.inventory.ContainerEnchantment;
import gregtech.api.metatileentity.BaseMetaTileEntity;

public class MachineMenus {

    public interface Host {

        void ipclassic$initialize(int variant, ForgeDirection facing);
    }

    public interface GuardedSync {

        void ipclassic$bind();

        boolean ipclassic$bound();

        TileEntity ipclassic$owner();
    }

    private static boolean installed;
    private static boolean modular;
    private static boolean etFuturum;

    private MachineMenus() {}

    public static void register() {
        StorageInteractions.register();
        ControllerMenus.install();
        if (Mods.IronChest.isModLoaded() && Mods.IronChest.isVersion("6.1.13")) ironChests();
        if (Mods.etFuturumBlocks()) installEtFuturum();
        if (Mods.aeSupported()) installMe();
        if (Mods.enderMenus()) installEnder();
        modular = Mods.modularMenus();
        if (modular) installTiles();
        if (Mods.machineMenus()) installMachines();
    }

    @Optional.Method(modid = Mods.Id.IRON_CHEST)
    private static void ironChests() {
        PortalTileMenus.register(
            new InventoryMenuAdapter(Mods.IronChest.container(), "BlockIronChest", MachineMenus::ironChestScreen));
    }

    private static int ironChestScreen(int metadata) {
        return metadata >= 0 && metadata <= 10 ? metadata : -1;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    private static void installEtFuturum() {
        try {
            PortalTileMenus.register(new EtFuturumMenus());
            PortalContainerSession.registerTemporaryInputs(ContainerEnchantment.class);
            etFuturum = true;
            ImmersivePortals.LOG.info("Enabled native portal menus for Et Futurum's replacement blocks");
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Native Et Futurum menus are unavailable", failure);
        }
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static void installMe() {
        try {
            if (AeMenus.guarded()) {
                PortalTileMenus.register(new AeMenus());
                ImmersivePortals.LOG.info("Enabled native portal menus for AE2 standalone machines and sky chests");
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Native AE2 menus are unavailable", failure);
        }
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static void installEnder() {
        try {
            PortalTileMenus.register(new EnderMenus());
            ImmersivePortals.LOG.info("Enabled native portal menus for Ender IO's SAG Mill and Alloy Smelter");
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Native Ender IO menus are unavailable", failure);
        }
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static void installTiles() {
        PortalTileFactory.install();
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static void installMachines() {
        try {
            if (PortalMachineFactory.install()) {
                installed = true;
                ImmersivePortals.LOG.info("Enabled native portal menus for compatible GregTech machines");
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Native machine menus are unavailable", failure);
        }
    }

    public static boolean replacedBeacon(Block block) {
        return etFuturum && beacon(block);
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    private static boolean beacon(Block block) {
        return EtFuturumMenus.beacon(block);
    }

    public static boolean supported(Block block) {
        return gregTech(block) || PortalTileMenus.adapter(block) != null;
    }

    public static boolean gregTech(Block block) {
        return installed && GregTechTools.machine(block);
    }

    public static boolean available(TileEntity tile) {
        return Mods.gtMachines() && available(tile, null);
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static boolean available(TileEntity tile, GtMenuCovers covers) {
        if (!(tile instanceof BaseMetaTileEntity host) || !host.canAccessData()
            || host.privateAccess()
            || host.getMetaTileID() <= 0
            || host.getMetaTileID() > Short.MAX_VALUE
            || host.getFrontFacing() == ForgeDirection.UNKNOWN) return false;
        var controller = host.getMetaTileEntity();
        if (controller == null || controller.getBaseMetaTileEntity() != host) return false;
        if (covers != null) return Mods.machineCoverMenus() && covers.current(host);
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (host.hasCoverAtSide(side)) return false;
        }
        return true;
    }

    public static boolean activate(Target target, BooleanSupplier nativeClick) {
        if (!PortalInteraction.remote(target.player())) return false;
        var block = target.block();
        if (gregTech(block)) return activateMachine(target, nativeClick);
        var adapter = PortalTileMenus.adapter(block);
        return adapter != null && PortalTileMenus.activate(target, adapter, nativeClick);
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static boolean activateMachine(Target target, BooleanSupplier nativeClick) {
        if (target.hit().sideHit < 0 || target.hit().sideHit >= ForgeDirection.VALID_DIRECTIONS.length) return false;
        if (Mods.legacyMachineMenus() && legacyTarget(target.tile())) return activateLegacy(target, nativeClick);
        return PortalMachineFactory.activate(target, nativeClick);
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static boolean legacyTarget(TileEntity tile) {
        return tile instanceof BaseMetaTileEntity host && !PortalMachineFactory.modular(host.getMetaTileEntity());
    }

    @Optional.Method(modid = Mods.Id.LEGACY_MODULAR_UI)
    private static boolean activateLegacy(Target target, BooleanSupplier nativeClick) {
        return LegacyMachineMenu.activate(target, nativeClick);
    }

    public static boolean openingLegacy(EntityPlayerMP player, Object controller) {
        return Mods.legacyMachineMenus() && legacyController(player, controller);
    }

    @Optional.Method(modid = Mods.Id.LEGACY_MODULAR_UI)
    private static boolean legacyController(EntityPlayerMP player, Object controller) {
        return PortalTileMenus.opening() instanceof LegacyMachineMenu menu && menu.opening(player, controller);
    }

    public static boolean remoteMachine(EntityPlayerMP player) {
        return PortalInteraction.remote(player) || PortalContainerSession.remoteCallback(player)
            || installed && remoteMachine(player.openContainer)
            || Mods.legacyMachineMenus() && legacyMenu(player.openContainer);
    }

    @Optional.Method(modid = Mods.Id.LEGACY_MODULAR_UI)
    private static boolean legacyMenu(Container menu) {
        return PortalTileMenus.active(menu, LegacyMachineMenu.class);
    }

    public static boolean isolated(Container menu) {
        return PortalTileMenus.active(menu) || modular && remoteMachine(menu);
    }

    /*
     * Only a watched, same-world container can use its native packet without a portal session identifier.
     */
    public static boolean nativePacket(EntityPlayerMP player, Container menu, Runnable action) {
        if (isolated(menu)) return true;
        if (!PortalContainerSession.tracked(menu)) return false;
        PortalContainerSession
            .dispatch(player, menu, () -> { if (!PortalContainerSession.remoteCallback(player)) action.run(); });
        return true;
    }

    /*
     * Capture the receiving window by identity. Resolve the world and tile only inside the server callback.
     */
    public static boolean queueNative(EntityPlayerMP player, Consumer<Target> action) {
        var menu = player.openContainer;
        if (PortalTileMenus.active(menu)) return true;
        if (!PortalContainerSession.tracked(menu)) return false;
        PortalNetwork.enqueue(player, () -> nativePacket(player, menu, () -> {
            var target = PortalContainerSession.currentTarget();
            if (target != null && target.world() == player.worldObj && target.tile() != null) action.accept(target);
        }));
        return true;
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static boolean remoteMachine(Container menu) {
        return ModularMenus.remote(menu);
    }

    public static TileEntity nativeOwner(Container menu, EntityPlayerMP player) {
        return modular ? nativeModularOwner(menu, player) : null;
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static TileEntity nativeModularOwner(Container menu, EntityPlayerMP player) {
        return ModularMenus.nativeOwner(menu, player);
    }

    public static boolean validate(Container menu, EntityPlayerMP player) {
        return (!modular || validateModular(menu, player)) && PortalTileMenus.validate(menu, player);
    }

    @Optional.Method(modid = Mods.Id.MODULAR_UI)
    private static boolean validateModular(Container menu, EntityPlayerMP player) {
        return ModularMenus.validate(menu, player);
    }

}
