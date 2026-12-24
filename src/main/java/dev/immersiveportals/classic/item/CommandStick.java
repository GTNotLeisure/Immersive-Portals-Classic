package dev.immersiveportals.classic.item;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandException;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.editor.PassageProbe;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.editor.PortalEdit;
import dev.immersiveportals.classic.editor.PortalReport;

public class CommandStick extends PortalToolItem {

    private static final String MODE_TAG = "ipclassicPreset";

    public CommandStick() {
        setUnlocalizedName("ipclassic.command_stick");
        setTextureName(ImmersivePortals.MOD_ID + ":command_stick");
        setFull3D();
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void getSubItems(Item item, CreativeTabs tab, List<ItemStack> items) {
        items.add(new ItemStack(item));
        if (tab != PortalCreativeTab.INSTANCE) return;
        for (var preset : Preset.values()) {
            if (preset == Preset.INFO) continue;
            var stack = new ItemStack(item);
            var tag = new NBTTagCompound();
            tag.setString(MODE_TAG, preset.name());
            stack.setTagCompound(tag);
            items.add(stack);
        }
    }

    public enum Preset {

        INFO("info"),
        TRAVEL("travel"),
        INTERACT("interact"),
        RETURN("twoway"),
        BOTH_FACES("twosided"),
        STATS("stats"),
        LIST("list"),
        PROBE("probe");

        private static final Preset[] ALL = values();
        private final String key;

        private Preset(String key) {
            this.key = "ipclassic.stick." + key;
        }

        public String key() {
            return key;
        }

        public boolean needsPortal() {
            return this != STATS && this != LIST;
        }

        public static Preset read(ItemStack stack) {
            if (stack.hasTagCompound()) {
                String name = stack.getTagCompound()
                    .getString(MODE_TAG);
                for (var preset : ALL) {
                    if (preset.name()
                        .equals(name)) return preset;
                }
            }
            return INFO;
        }

        public Preset next() {
            return ALL[(ordinal() + 1) % ALL.length];
        }
    }

    @Override
    public boolean onItemUseFirst(ItemStack stack, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        // Forge returns before sending a block-use packet when this hook consumes the click.
        if (world.isRemote) useInAir(player, world, stack);
        return true;
    }

    @SideOnly(Side.CLIENT)
    private static void useInAir(EntityPlayer player, World world, ItemStack stack) {
        Minecraft.getMinecraft().playerController.sendUseItem(player, world, stack);
    }

    @Override
    public int getMaxItemUseDuration(ItemStack stack) {
        return 72000;
    }

    @Override
    public ItemStack onItemRightClick(ItemStack stack, World world, EntityPlayer player) {
        player.setItemInUse(stack, getMaxItemUseDuration(stack));
        return stack;
    }

    @Override
    public void onPlayerStoppedUsing(ItemStack stack, World world, EntityPlayer player, int remaining) {
        // Resolve once on release so a held click cannot repeatedly invert the same setting.
        if (world.isRemote || player.getHeldItem() != stack) return;
        try {
            var registry = PortalRegistry.get(world);
            PortalEdit.requirePermission(registry, player, null);
            Preset preset = Preset.read(stack);
            if (player.isSneaking()) {
                Preset next = preset.next();
                if (!stack.hasTagCompound()) stack.setTagCompound(new NBTTagCompound());
                stack.getTagCompound()
                    .setString(MODE_TAG, next.name());
                player.inventory.markDirty();
                player.inventoryContainer.detectAndSendChanges();
                PortalReport.line(player, "stick.mode", new ChatComponentTranslation(next.key));
            } else if (preset == Preset.STATS) {
                PortalReport.stats(player, registry);
            } else if (preset == Preset.LIST) {
                PortalReport.list(player, registry, 1);
            } else {
                useOnPortal(player, registry, preset);
            }
        } catch (CommandException ex) {
            error(player, ex.getMessage(), ex.getErrorOjbects());
        } catch (IllegalArgumentException ex) {
            error(player, "ipclassic.error.invalid", ex.getMessage());
        }
    }

    private static void useOnPortal(EntityPlayer player, PortalRegistry registry, Preset preset) {
        var nearby = registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
        var face = PortalAnchor.select(player, nearby, false);
        if (face == null) throw new CommandException("ipclassic.stick.aim", PortalAnchor.RANGE);
        var group = face.group();
        PortalEdit.requirePermission(registry, player, group);
        if (preset == Preset.PROBE) {
            PassageProbe.inspect(player, face);
            return;
        }
        if (preset == Preset.INFO) {
            PortalReport.info(player, group);
            return;
        }

        var edit = new PortalEdit(group);
        boolean enabled;
        switch (preset) {
            case TRAVEL, INTERACT -> {
                int flag = preset == Preset.TRAVEL ? PortalFlags.TELEPORTABLE : PortalFlags.INTERACTABLE;
                var spec = group.primary();
                enabled = !spec.hasFlag(flag);
                edit.setFlags(PortalFlags.with(spec.flags(), flag, enabled));
            }
            case RETURN -> {
                enabled = !group.twoWay();
                edit.setTwoWay(enabled);
            }
            case BOTH_FACES -> {
                enabled = !group.twoSided();
                edit.setTwoSided(enabled);
            }
            default -> throw new IllegalArgumentException(preset.name());
        }
        edit.save(player);
        PortalReport.line(
            player,
            "ui.toggle",
            new ChatComponentTranslation(preset.key),
            new ChatComponentTranslation(enabled ? "ipclassic.ui.on" : "ipclassic.ui.off"));
    }

    private static void error(EntityPlayer player, String key, Object... args) {
        var message = new ChatComponentTranslation(key, args);
        message.getChatStyle()
            .setColor(EnumChatFormatting.RED);
        player.addChatMessage(message);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, EntityPlayer player, List<String> lines, boolean advanced) {
        var preset = Preset.read(stack);
        lines.add(
            EnumChatFormatting.AQUA + StatCollector
                .translateToLocalFormatted("ipclassic.stick.mode", StatCollector.translateToLocal(preset.key)));
        lines.add(StatCollector.translateToLocal("ipclassic.stick.use"));
        lines.add(StatCollector.translateToLocal("ipclassic.stick.cycle"));
        if (preset.needsPortal()) {
            lines.add(StatCollector.translateToLocalFormatted("ipclassic.stick.aim", PortalAnchor.RANGE));
        }
    }
}
