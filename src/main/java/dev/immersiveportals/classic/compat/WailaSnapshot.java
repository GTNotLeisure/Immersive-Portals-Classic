package dev.immersiveportals.classic.compat;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraftforge.common.config.Configuration;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.PortalTargeting.TargetView;
import dev.immersiveportals.classic.net.InspectReply.PartStatus;
import dev.immersiveportals.classic.net.InspectReply.Status;
import mcp.mobius.waila.api.IWailaBlock;
import mcp.mobius.waila.api.IWailaDataProvider;
import mcp.mobius.waila.api.SpecialChars;
import mcp.mobius.waila.api.impl.ConfigHandler;
import mcp.mobius.waila.api.impl.DataAccessorCommon;
import mcp.mobius.waila.api.impl.ModuleRegistrar;
import mcp.mobius.waila.api.impl.TipList;
import mcp.mobius.waila.cbcore.LangUtil;
import mcp.mobius.waila.cbcore.Layout;
import mcp.mobius.waila.client.KeyEvent;
import mcp.mobius.waila.overlay.Tooltip;
import mcp.mobius.waila.utils.Constants;

@SideOnly(Side.CLIENT)
public class WailaSnapshot extends DataAccessorCommon {

    private class Lines extends TipList<String, String> {

        private WailaSnapshot owner() {
            return WailaSnapshot.this;
        }
    }

    public static DataAccessorCommon accessor(DataAccessorCommon original, List<String> text) {
        return text instanceof Lines snapshot ? snapshot.owner() : original;
    }

    private final ModuleRegistrar registry = ModuleRegistrar.instance();
    private final ConfigHandler config = ConfigHandler.instance();
    private TipList<String, String> lines;
    private TipList<String, String> beforeTag;
    private Status status;
    private PartStatus partStatus;
    private NBTTagCompound partData;

    private WailaSnapshot(World world, TargetView view) {
        var viewer = PortalTargets.viewer();
        if (viewer == null) viewer = Minecraft.getMinecraft().thePlayer;
        set(world, viewer, PortalInspection.copyHit(view.hit()), viewer, PortalTargeting.partialTicks());
    }

    public WailaSnapshot(World world, TargetView view, boolean liquids) {
        this(world, view);
        if (block != null) {
            var candidate = displayStack(block, null);
            if (tileEntity != null) candidate = displayStack(tileEntity, candidate);
            if (candidate != null) stack = new ItemStack(candidate.getItem(), 1, candidate.getItemDamage());
            if (block.hasTileEntity(metadata)) {
                stack = PortalInspection.display(view, liquids, stack);
                status = PortalInspection.status();
                partStatus = PortalInspection.partStatus();
            } else PortalInspection.dismiss(liquids);
        } else {
            PortalInspection.dismiss(liquids);
            if (entity != null) entity = displayEntity();
        }
    }

    public void decorate(TargetView view) {
        if (block == null || stack == null || stack.getItem() == null || !registry.hasBlockDecorator(block)) return;
        var display = new WailaSnapshot(world, view);
        if (display.block != block || display.metadata != metadata || display.tileEntity != tileEntity) return;
        display.stack = stack.copy();
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDepthMask(false);
            for (var group : registry.getBlockDecorators(block)
                .values()) {
                for (var decorator : group) {
                    GL11.glPushMatrix();
                    try {
                        decorator.decorateBlock(display.stack, display, config);
                    } catch (RuntimeException | LinkageError failure) {
                        PortalWaila.warn(failure);
                    } finally {
                        GL11.glPopMatrix();
                    }
                }
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private Entity displayEntity() {
        for (var group : registry.getOverrideEntityProviders(entity)
            .values()) {
            for (var provider : group) {
                try {
                    var replacement = provider.getWailaOverride(this, config);
                    if (replacement != null && !replacement.isDead
                        && replacement.worldObj == world
                        && !PortalWaila.hidden(replacement)) return replacement;
                } catch (RuntimeException | LinkageError failure) {
                    PortalWaila.warn(failure);
                }
            }
        }
        return entity;
    }

    /*
     * Waila ranks block candidates before tile candidates at equal damage.
     */
    private ItemStack displayStack(Object target, ItemStack best) {
        for (var group : registry.getStackProviders(target)
            .values()) {
            for (var provider : group) {
                try {
                    var item = provider.getWailaStack(this, config);
                    if (item != null && item.getItem() != null
                        && (best == null || item.getItemDamage() > best.getItemDamage())) best = item;
                } catch (RuntimeException | LinkageError failure) {
                    PortalWaila.warn(failure);
                }
            }
        }
        return best;
    }

    @Override
    public NBTTagCompound getNBTData() {
        if (partData != null) return partData;
        // Keep text already emitted by this provider (e.g. the side and IO mode) but discard
        // its later guesses about energy or inventory. Other providers still run independently.
        if (lines != null && beforeTag == null) {
            beforeTag = new TipList<>();
            for (var line : lines) beforeTag.add(line, lines.getTags(line));
        }
        return new NBTTagCompound();
    }

    private void append(Supplier<List<String>> provider) {
        beforeTag = null;
        try {
            var output = provider.get();
            if (beforeTag == null && output != null && output != lines) {
                lines.clear();
                lines.addAll(output);
            }
        } catch (RuntimeException | LinkageError failure) {
            PortalWaila.warn(failure);
        } finally {
            if (beforeTag != null) lines = beforeTag;
            beforeTag = null;
        }
    }

    private void entityLines(Layout layout) {
        var providers = switch (layout) {
            case HEADER -> registry.getHeadEntityProviders(entity);
            case BODY -> registry.getBodyEntityProviders(entity);
            case FOOTER -> registry.getTailEntityProviders(entity);
        };
        for (var group : providers.values()) {
            for (var provider : group) {
                append(() -> switch (layout) {
                    case HEADER -> provider.getWailaHead(entity, lines, this, config);
                    case BODY -> provider.getWailaBody(entity, lines, this, config);
                    case FOOTER -> provider.getWailaTail(entity, lines, this, config);
                });
            }
        }
    }

    private Map<Integer, List<IWailaDataProvider>> providers(Layout layout, Object target) {
        return switch (layout) {
            case HEADER -> registry.getHeadProviders(target);
            case BODY -> registry.getBodyProviders(target);
            case FOOTER -> registry.getTailProviders(target);
        };
    }

    @SuppressWarnings("deprecation")
    private void blockLines(Layout layout) {
        if (block instanceof IWailaBlock provider) {
            append(() -> switch (layout) {
                case HEADER -> provider.getWailaHead(stack, lines, this, config);
                case BODY -> provider.getWailaBody(stack, lines, this, config);
                case FOOTER -> provider.getWailaTail(stack, lines, this, config);
            });
            return;
        }
        var providers = providers(layout, block);
        if (tileEntity != null) providers.putAll(providers(layout, tileEntity));
        for (var group : providers.values()) {
            for (var provider : group) {
                append(() -> switch (layout) {
                    case HEADER -> provider.getWailaHead(stack, lines, this, config);
                    case BODY -> body(provider);
                    case FOOTER -> provider.getWailaTail(stack, lines, this, config);
                });
            }
        }
    }

    private List<String> body(IWailaDataProvider provider) {
        List<String> output;
        partData = WailaParts.display(provider, tileEntity, mop, stack, partStatus);
        try {
            output = provider.getWailaBody(stack, lines, this, config);
        } finally {
            partData = null;
        }
        if (beforeTag == null && provider.hasWailaAdvancedBody(stack, this, config)) {
            var key = KeyEvent.key_show_advanced;
            if (key.getIsKeyPressed()) return provider.getWailaAdvancedBody(stack, output, this, config);
            output.add(
                LangUtil.translateG("hud.msg.holdkeymoreinfo", GameSettings.getKeyDisplayString(key.getKeyCode())));
        }
        return output;
    }

    private List<String> section(Layout layout) {
        lines = new TipList<>();
        if (entity == null) blockLines(layout);
        else entityLines(layout);
        return lines;
    }

    public Tooltip tooltip(String route) {
        var result = new Lines();
        boolean icon = stack != null && stack.getItem() != null;
        boolean providers = entity != null || icon;
        if (providers) result
            .addAll(entity == null ? PortalTooltip.overlay(() -> section(Layout.HEADER)) : section(Layout.HEADER));
        else result.add(block.getLocalizedName());
        var body = providers ? section(Layout.BODY) : new TipList<String, String>();
        PortalInspection.gauges(body, status);
        String shift = entity == null ? Constants.CFG_WAILA_SHIFTBLOCK : Constants.CFG_WAILA_SHIFTENTS;
        if (!body.isEmpty() && !player.isSneaking() && config.getConfig(Configuration.CATEGORY_GENERAL, shift, false)) {
            var key = Minecraft.getMinecraft().gameSettings.keyBindSneak;
            result.add(
                SpecialChars.ITALIC + LangUtil
                    .translateG("hud.msg.holdkeymoreinfo", GameSettings.getKeyDisplayString(key.getKeyCode())));
        } else result.addAll(body);
        result.add(route);
        if (!providers) return new Tooltip(result, false);
        result.addAll(section(Layout.FOOTER));
        lines = null;
        return entity == null ? new Tooltip(result, stack) : new Tooltip(result, entity);
    }
}
