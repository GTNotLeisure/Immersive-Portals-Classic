package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
import net.minecraft.world.IBlockAccess;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTargeting.TargetView;
import dev.immersiveportals.classic.compat.WailaParts;
import dev.immersiveportals.classic.compat.WailaParts.Mount;
import dev.immersiveportals.classic.net.InspectReply.Energy;
import dev.immersiveportals.classic.net.InspectReply.Key;
import dev.immersiveportals.classic.net.InspectReply.PartStatus;
import dev.immersiveportals.classic.net.InspectReply.Status;
import dev.immersiveportals.classic.net.InspectRequest;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.portal.PortalRay;

@SideOnly(Side.CLIENT)
public class PortalInspection {

    private enum Format {
        TAGGED,
        DETAILS,
        ITEM
    }

    private static Locale locale;
    private static NumberFormat numbers;
    private static NumberFormat percent;
    private static Format supported;
    private static int sequence;
    private static long nextRequest;
    private static Sample blocks;
    private static Sample fluids;
    private static Sample selected;

    private static class Sample {

        private final Key key;
        private final int side;
        private final int part;
        private final int mount;
        private final WeakReference<Object> component;
        private final boolean inspectable;
        private final WeakReference<IBlockAccess> world;
        private final WeakReference<TileEntity> tile;
        private final PortalRay path;
        private Item variant;
        private int damage;
        private Status status;
        private PartStatus partStatus;
        private Format format;
        private int request;
        private boolean liquids;
        private long seen;
        private long refresh;
        private long expires;

        private Sample(TargetView view, Key key, TileEntity owner, Mount selection) {
            this.key = key;
            side = view.hit().sideHit;
            part = PortalRay.part(view.hit());
            mount = selection == null ? -1 : selection.side();
            component = selection == null ? null : new WeakReference<>(selection.part());
            inspectable = selection == null || selection.inspectable() && side >= 0 && side < 6;
            world = new WeakReference<>(view.blocks());
            tile = owner == null ? null : new WeakReference<>(owner);
            path = view.ray();
            format = supported == null ? Format.TAGGED : supported;
        }

        private boolean matches(TargetView view, Key current, TileEntity owner, Mount selection) {
            return key.equals(current) && view.hit().sideHit == side
                && PortalRay.part(view.hit()) == part
                && (selection == null ? component == null
                    : component != null && mount == selection.side() && component.get() == selection.part())
                && world.get() == view.blocks()
                && view.ray()
                    .samePath(path)
                && (tile == null ? owner == null : owner != null && !owner.isInvalid() && tile.get() == owner);
        }

        private void query(boolean traceLiquids, long now) {
            seen = now;
            if (!inspectable || now < nextRequest || now < refresh) return;
            /*
             * Let the other active HUD refresh first when its target has waited longer.
             */
            var other = traceLiquids ? blocks : fluids;
            if (other != null && other != this
                && other.inspectable
                && now - other.seen < 250
                && other.refresh < refresh
                && !other.expired(now)) return;
            /*
             * Older servers ignore unknown lengths. Retain the first working format for this connection.
             */
            if (mount < 0 && supported != null) format = supported;
            if (request == 0) {
                sequence = sequence == Integer.MAX_VALUE ? 1 : sequence + 1;
                request = sequence;
            } else if (mount < 0 && supported == null) {
                format = format == Format.TAGGED ? Format.DETAILS : Format.ITEM;
            }
            liquids = traceLiquids;
            PortalNetwork.sendToServer(
                mount < 0
                    ? new InspectRequest(
                        key.face(),
                        liquids,
                        format != Format.ITEM,
                        format == Format.TAGGED ? request : 0)
                    : new InspectRequest(key.face(), liquids, request, side, part, mount));
            nextRequest = now + 250;
            refresh = now + (status != null || partStatus != null || variant == null ? 500 : 1000);
        }

        private boolean current(boolean traceLiquids) {
            if ((traceLiquids ? fluids : blocks) != this) return false;
            var view = PortalTargeting.inspect(traceLiquids);
            if (view == null || view.ray() == null || view.hit().entityHit != null) return false;
            var hit = view.hit();
            var owner = view.blocks()
                .getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
            return matches(view, Key.at(view.ray(), hit, view.blocks()), owner, WailaParts.select(owner, hit));
        }

        private boolean accept(Key reply, Item item, int damage, Status next, int id, PartStatus values) {
            if (request == 0 || !key.equals(reply)
                || (mount < 0 ? values != null : id <= 0 || values == null || values.mount() != mount)
                || (id == 0 ? format == Format.TAGGED : id != request)
                || !current(liquids) && !current(!liquids)) return false;
            variant = item;
            this.damage = damage;
            request = 0;
            status = next;
            partStatus = values;
            if (mount < 0) {
                if (id > 0) format = Format.TAGGED;
                else if (next != null) format = Format.DETAILS;
                supported = format;
            }
            long delay = next == null && values == null ? 1000 : 250;
            refresh = Minecraft.getSystemTime() + delay;
            expires = refresh + Math.max(delay, 500);
            return true;
        }

        private boolean expired(long now) {
            return variant != null && now >= expires;
        }
    }

    private PortalInspection() {}

    public static void clear() {
        dismiss();
        supported = null;
        nextRequest = 0;
    }

    public static void dismiss() {
        blocks = fluids = selected = null;
    }

    /*
     * A HUD may see a liquid surface while another still sees a machine behind it.
     */
    public static void dismiss(boolean liquids) {
        if (liquids) fluids = null;
        else blocks = null;
        selected = null;
    }

    /*
     * Providers may annotate their local hit. Never expose the mutable target used for input dispatch.
     */
    public static MovingObjectPosition copyHit(MovingObjectPosition hit) {
        return PortalRay.copyHit(hit);
    }

    public static ItemStack display(TargetView view, boolean liquids, ItemStack fallback) {
        if (!PortalTargeting.current(view.ray())) {
            dismiss(liquids);
            return fallback;
        }
        var hit = view.hit();
        var key = Key.at(view.ray(), hit, view.blocks());
        var owner = view.blocks()
            .getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
        long now = Minecraft.getSystemTime();
        var sample = liquids ? fluids : blocks;
        var selection = WailaParts.select(owner, hit);
        if (sample == null || sample.expired(now) || !sample.matches(view, key, owner, selection)) {
            var other = liquids ? blocks : fluids;
            sample = other != null && !other.expired(now) && other.matches(view, key, owner, selection) ? other
                : new Sample(view, key, owner, selection);
            if (liquids) fluids = sample;
            else blocks = sample;
        }
        selected = sample;
        sample.query(liquids, now);
        return sample.variant == null ? fallback : new ItemStack(sample.variant, 1, sample.damage);
    }

    public static void gauges(List<String> lines, Status status) {
        if (status == null) return;
        var current = Locale.getDefault(Locale.Category.FORMAT);
        if (!current.equals(locale)) {
            locale = current;
            numbers = NumberFormat.getNumberInstance(current);
            percent = NumberFormat.getPercentInstance(current);
            percent.setMaximumFractionDigits(1);
        }
        if (status.energy() != Energy.NONE) {
            boolean ae = status.energy() == Energy.AE;
            String stored = ae ? numbers.format(status.stored() / 1000.0) : numbers.format(status.stored());
            String capacity = ae ? numbers.format(status.capacity() / 1000.0) : numbers.format(status.capacity());
            lines.add(
                StatCollector.translateToLocalFormatted(
                    "ipclassic.waila.energy",
                    stored,
                    capacity,
                    status.energy()
                        .name()));
        }
        if (status.progress() >= 0) {
            lines.add(
                StatCollector
                    .translateToLocalFormatted("ipclassic.waila.progress", percent.format(status.progress() / 1000.0)));
        }
    }

    public static Status status() {
        return selected != null && Minecraft.getSystemTime() < selected.expires ? selected.status : null;
    }

    public static PartStatus partStatus() {
        return selected != null && Minecraft.getSystemTime() < selected.expires ? selected.partStatus : null;
    }

    public static void accept(Key key, int item, int damage, Status next) {
        accept(key, item, damage, next, 0);
    }

    public static void accept(Key key, int item, int damage, Status next, int request) {
        accept(key, item, damage, next, request, null);
    }

    public static void accept(Key key, int item, int damage, Status next, int request, PartStatus values) {
        if (item < 0 || damage < 0) return;
        var type = Item.getItemById(item);
        if (type == null || blocks != null && blocks.accept(key, type, damage, next, request, values)) return;
        if (fluids != null && fluids != blocks) fluids.accept(key, type, damage, next, request, values);
    }
}
