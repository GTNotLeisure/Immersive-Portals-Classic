package dev.immersiveportals.classic.frameless;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.editor.EditorHud;
import dev.immersiveportals.classic.editor.EditorStyle;
import dev.immersiveportals.classic.editor.PortalReport;
import dev.immersiveportals.classic.editor.WandState;
import dev.immersiveportals.classic.item.PortalCreativeTab;
import dev.immersiveportals.classic.item.PortalToolItem;

public class DoorTool extends PortalToolItem {

    public enum Kind {

        ANCHOR("portal_anchor"),
        TUNER("portal_tuner"),
        LAUNCHER("portal_launcher");

        private final String icon;

        private Kind(String icon) {
            this.icon = icon;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public DoorSettings defaults() {
            return this == LAUNCHER ? DoorSettings.LAUNCHER : DoorSettings.ANCHOR;
        }
    }

    private static final String STATE = "ipclassicFrameless";
    private final Kind kind;

    public DoorTool(Kind kind) {
        this.kind = kind;
        setTextureName(ImmersivePortals.MOD_ID + ":" + kind.icon);
        if (kind != Kind.ANCHOR) setFull3D();
    }

    public static void register() {
        for (var kind : Kind.values()) GameRegistry.registerItem(new DoorTool(kind), "portal_" + kind.key());
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void getSubItems(Item item, CreativeTabs tab, List<ItemStack> items) {
        items.add(new ItemStack(item));
        if (kind != Kind.TUNER || tab != PortalCreativeTab.INSTANCE) return;
        for (var mode : WandState.Mode.values()) {
            if (mode == WandState.Mode.QUICK) continue;
            var stack = new ItemStack(item);
            WandState.preset(stack, mode);
            items.add(stack);
        }
    }

    public Kind kind() {
        return kind;
    }

    public static boolean isTuner(ItemStack stack) {
        return stack != null && stack.getItem() instanceof DoorTool tool && tool.kind == Kind.TUNER;
    }

    public static DoorTool held(EntityPlayer player) {
        if (player == null) return null;
        var stack = player.getHeldItem();
        return stack != null && stack.stackSize == 1 && stack.getItem() instanceof DoorTool tool ? tool : null;
    }

    private static NBTTagCompound existing(ItemStack stack) {
        var root = stack.getTagCompound();
        return root != null && root.hasKey(STATE, Constants.NBT.TAG_COMPOUND) ? root.getCompoundTag(STATE) : null;
    }

    private static NBTTagCompound data(ItemStack stack) {
        var tag = existing(stack);
        return tag == null ? new NBTTagCompound() : tag;
    }

    public DoorSettings settings(ItemStack stack) {
        var tag = existing(stack);
        if (tag == null) return kind.defaults();
        if (kind == Kind.LAUNCHER && tag.hasKey("PendingSize") && tag.hasKey("Most") && tag.hasKey("Least"))
            return DoorSettings.unpack(tag.getInteger("PendingSize"))
                .forLauncher();
        var settings = DoorSettings.read(tag, kind.defaults());
        if (kind == Kind.LAUNCHER) return settings.forLauncher();
        return settings.range() == DoorSettings.LAUNCHER.range() ? kind.defaults()
            .sizeOf(settings) : settings;
    }

    public static UUID selected(ItemStack stack) {
        var tag = existing(stack);
        return tag != null && tag.hasKey("Most") && tag.hasKey("Least")
            ? new UUID(tag.getLong("Most"), tag.getLong("Least"))
            : null;
    }

    public static DoorSite savedSite(ItemStack stack) {
        var tag = existing(stack);
        return tag != null && tag.hasKey("Site") ? DoorSite.read(tag.getCompoundTag("Site")) : null;
    }

    public static int limitRange(int requested) {
        return Math.max(8, Math.min(PortalConfig.launcherMaxRange, requested));
    }

    public static DoorPlacement floating(ItemStack stack) {
        return DoorPlacement.read(stack == null ? null : existing(stack));
    }

    public static int grid(ItemStack stack) {
        var tag = stack == null ? null : existing(stack);
        if (tag == null || !tag.hasKey("Grid")) return 2;
        int grid = tag.getInteger("Grid");
        return WandState.validGrid(grid) ? grid : 2;
    }

    protected void configure(EntityPlayerMP player, DoorRequest.Intent intent) {
        int range = intent.destination();
        if (!WandState.validGrid(intent.grid()) || kind == Kind.TUNER
            || (kind == Kind.LAUNCHER ? range != limitRange(range) : range != 0)) return;
        var stack = player.getHeldItem();
        var pending = kind == Kind.LAUNCHER ? DoorFlights.pending(player, stack) : null;
        if (kind == Kind.LAUNCHER) syncLauncher(stack, pending);
        var tag = data(stack);
        tag.setInteger("Grid", intent.grid());
        intent.placement()
            .write(tag);
        if (kind == Kind.LAUNCHER) tag.setInteger("Range", range);
        if (pending == null) settings(stack).sizeOf(intent.settings())
            .write(tag);
        stack.setTagInfo(STATE, tag);
        DoorServer.changed(player);
    }

    public static int launcherRange(ItemStack stack) {
        var tag = existing(stack);
        if (tag != null && tag.hasKey("Range")) {
            return limitRange(tag.getInteger("Range"));
        }
        return PortalConfig.launcherMaxRange;
    }

    public static void saveRange(ItemStack stack, int range) {
        var tag = data(stack);
        tag.setInteger("Range", limitRange(range));
        stack.setTagInfo(STATE, tag);
    }

    public static void save(ItemStack stack, DoorSettings settings, UUID selection, DoorSite site) {
        var tag = data(stack);
        settings.write(tag);
        setSelection(tag, selection, site);
        stack.setTagInfo(STATE, tag);
    }

    public static UUID pairing(ItemStack stack) {
        var tag = isTuner(stack) ? existing(stack) : null;
        return tag != null && tag.getBoolean("ManualPair") ? selected(stack) : null;
    }

    public static void remember(ItemStack stack, DoorEndpoint door) {
        var tag = data(stack);
        setSelection(tag, door == null ? null : door.id(), door == null ? null : door.site());
        if (door != null) tag.setBoolean("ManualPair", true);
        stack.setTagInfo(STATE, tag);
    }

    private static void setSelection(NBTTagCompound tag, UUID id, DoorSite site) {
        tag.removeTag("ManualPair");
        tag.removeTag("PendingSize");
        if (id == null || site == null) {
            tag.removeTag("Most");
            tag.removeTag("Least");
            tag.removeTag("Site");
            return;
        }
        tag.setLong("Most", id.getMostSignificantBits());
        tag.setLong("Least", id.getLeastSignificantBits());
        tag.setTag("Site", site.tag());
    }

    /**
     * A pending shot belongs to its player. The launcher's own size and range survive the temporary link.
     */
    public static boolean syncLauncher(ItemStack stack, DoorEndpoint shot) {
        if (stack == null || !(stack.getItem() instanceof DoorTool tool)
            || tool.kind != Kind.LAUNCHER
            || shot != null && (!shot.launcher() || shot.other() != null)) return false;
        if (shot == null && (!stack.hasTagCompound() || !stack.getTagCompound()
            .hasKey(STATE))) return false;
        var tag = data(stack);
        if (shot == null) {
            if (!tag.hasKey("Most") && !tag.hasKey("Least") && !tag.hasKey("Site") && !tag.hasKey("PendingSize"))
                return false;
            setSelection(tag, null, null);
            if (tag.hasNoTags()) {
                var root = stack.getTagCompound();
                root.removeTag(STATE);
                if (root.hasNoTags()) stack.setTagCompound(null);
            }
        } else {
            int size = shot.settings()
                .pack();
            if (tag.getInteger("PendingSize") == size && shot.id()
                .equals(selected(stack))
                && shot.site()
                    .equals(savedSite(stack)))
                return false;
            setSelection(tag, shot.id(), shot.site());
            tag.setInteger("PendingSize", size);
            stack.setTagInfo(STATE, tag);
        }
        return true;
    }

    @Override
    public void onUpdate(ItemStack stack, World world, Entity holder, int slot, boolean held) {
        if (!(world instanceof WorldServer server) || !(holder instanceof EntityPlayerMP player)
            || player.worldObj != world
            || !player.isEntityAlive()
            || stack.stackSize != 1
            || !held && (player.ticksExisted + slot) % 20 != 0) return;
        boolean tagged = stack.hasTagCompound() && stack.getTagCompound()
            .hasKey(STATE);
        if (!tagged && !(held && kind == Kind.LAUNCHER)) return;
        var owner = player.getUniqueID();
        if (kind == Kind.LAUNCHER) {
            var pending = DoorFlights.pending(player, stack);
            if (!held && pending != null
                && !pending.id()
                    .equals(selected(stack)))
                pending = null;
            if (syncLauncher(stack, pending)) DoorServer.changed(player);
            return;
        }
        var id = selected(stack);
        if (id == null) return;
        var selected = DoorLedger.get(server)
            .find(id);
        if (selected == null && kind == Kind.TUNER && pairing(stack) == null) {
            var group = PortalRegistry.get(server)
                .find(id);
            if (group != null && owner.equals(
                group.primary()
                    .owner())) {
                if ((player.ticksExisted + slot) % 20 != 0) return;
                selected = DoorEndpoint.from(group, false);
            }
        }
        if (selected != null && owner.equals(selected.owner()) && !selected.launcher()) {
            var saved = savedSite(stack);
            if (saved != null && (sameSite(saved, selected.site()) || sameSite(saved, selected.other()))) return;
        }
        setSelection(data(stack), null, null);
        DoorServer.changed(player);
    }

    private static boolean sameSite(DoorSite saved, DoorSite current) {
        return saved.equals(current) || saved.floating() && current != null
            && current.floating()
            && saved.dimension() == current.dimension()
            && saved.base()
                .equals(current.base());
    }

    @Override
    public String getUnlocalizedName() {
        return "ipclassic." + kind.key();
    }

    @Override
    public String getUnlocalizedName(ItemStack stack) {
        return getUnlocalizedName();
    }

    @Override
    @SideOnly(Side.CLIENT)
    public boolean hasEffect(ItemStack stack, int pass) {
        if (kind == Kind.TUNER) return selected(stack) != null || WandState.read(stack)
            .pending();
        return kind == Kind.ANCHOR && selected(stack) != null;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, EntityPlayer player, List<String> lines, boolean advanced) {
        var id = selected(stack);
        var site = id == null ? null : savedSite(stack);
        var state = kind == Kind.TUNER ? WandState.read(stack) : null;
        if (state != null) {
            String snap = StatCollector
                .translateToLocalFormatted("ipclassic." + WandState.snapKey(state.activeGrid()), state.activeGrid());
            String orient = StatCollector.translateToLocal(state.flat() ? "ipclassic.ui.flat" : "ipclassic.ui.upright");
            lines.add(
                EnumChatFormatting.GOLD + StatCollector.translateToLocalFormatted(
                    "ipclassic.wand.snap",
                    StatCollector.translateToLocal(
                        "ipclassic." + state.mode()
                            .key()),
                    snap,
                    orient));
            lines.add(
                EnumChatFormatting.AQUA + StatCollector.translateToLocalFormatted(
                    "ipclassic.wand.size",
                    PortalReport.number(state.previewWidth()),
                    PortalReport.number(state.previewHeight())));
            if (state.entry() != null) {
                var e = state.entry();
                lines.add(
                    EnumChatFormatting.GREEN + StatCollector.translateToLocalFormatted(
                        "ipclassic.shot.from",
                        e.dimension(),
                        PortalReport.number(
                            e.center()
                                .x()),
                        PortalReport.number(
                            e.center()
                                .y()),
                        PortalReport.number(
                            e.center()
                                .z())));
            }
        } else {
            var size = settings(stack);
            int grid = grid(stack);
            lines.add(
                EnumChatFormatting.GOLD
                    + EditorStyle.text("tool.snap", EditorStyle.text(WandState.snapKey(grid), grid)));
            lines.add(EnumChatFormatting.AQUA + EditorStyle.text("projector.size", size.width(), size.height()));
            var placement = floating(stack);
            if (placement.enabled()) lines.add(
                EnumChatFormatting.AQUA + EditorStyle.text("tool.floating")
                    + " · "
                    + EditorStyle.text("tool.distance")
                    + " "
                    + PortalReport.number(placement.distance()));
            if (kind == Kind.LAUNCHER) {
                lines.add(EnumChatFormatting.GOLD + EditorStyle.text("launcher.range", launcherRange(stack)));
                if (site != null) lines.add(EnumChatFormatting.YELLOW + EditorStyle.text("launcher.locked"));
            } else lines.add(EnumChatFormatting.GRAY + EditorStyle.text("anchor.extra"));
        }
        if (site != null) lines.add(
            EnumChatFormatting.GREEN + EditorStyle.text(
                "door.selection",
                id.toString()
                    .substring(0, 8),
                site.dimension(),
                site.x(),
                site.y(),
                site.z()));
        if (!showControls(lines)) return;
        switch (kind) {
            case ANCHOR -> controls(lines, "tool.settings", "anchor.use", "anchor.clear");
            case LAUNCHER -> {
                controls(lines, "tool.settings", "launcher.use", "launcher.clear");
                if (site == null) controls(lines, "launcher.height", "launcher.width");
                controls(lines, "launcher.extra");
            }
            case TUNER -> {
                controls(
                    lines,
                    state.mode()
                        .key() + ".controls");
                if (state.mode() == WandState.Mode.DRAG) controls(lines, "grid.drag.move");
                controls(lines, state.pending() ? "grid.back" : "grid.change", "grid.scroll", "wand.settings");
                if (state.mode() == WandState.Mode.QUICK || pairing(stack) != null)
                    controls(lines, "tuner.extra", "tuner.air");
                if (!state.pending()) controls(lines, "wand.pick");
                controls(lines, "wand.undo", "wand.transform", "wand.axis", "wand.adjust");
            }
        }
    }

    @Override
    public boolean onBlockStartBreak(ItemStack stack, int x, int y, int z, EntityPlayer player) {
        return true;
    }

    @Override
    public boolean onLeftClickEntity(ItemStack stack, EntityPlayer player, Entity target) {
        return true;
    }

    @Override
    public boolean onItemUseFirst(ItemStack stack, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        if (world.isRemote) {
            if (kind == Kind.TUNER) EditorHud.useTuner(player, stack, x, y, z, ForgeDirection.getOrientation(side));
            else DoorControls.use(player, kind);
        }
        return true;
    }

    @Override
    public ItemStack onItemRightClick(ItemStack stack, World world, EntityPlayer player) {
        if (world.isRemote) {
            if (kind == Kind.TUNER) EditorHud.useTuner(player, stack, 0, 0, 0, ForgeDirection.UNKNOWN);
            else DoorControls.use(player, kind);
        }
        return stack;
    }
}
