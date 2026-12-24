package dev.immersiveportals.classic.editor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Locale;

import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;

import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.TimingWindow.Summary;
import dev.immersiveportals.classic.core.portal.PortalFlags;

public class PortalReport {

    private static final int PAGE_SIZE = 6;

    private PortalReport() {}

    public static String number(double value) {
        if (value == (long) value) return Long.toString((long) value);
        return BigDecimal.valueOf(value)
            .setScale(4, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString();
    }

    public static String point(Vec3D point) {
        return number(point.x()) + " " + number(point.y()) + " " + number(point.z());
    }

    public static String traffic(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
    }

    public static void line(ICommandSender sender, String key, Object... args) {
        var message = new ChatComponentTranslation("ipclassic." + key, args);
        message.getChatStyle()
            .setColor(EnumChatFormatting.GRAY);
        sender.addChatMessage(message);
    }

    public static void stats(ICommandSender sender, PortalRegistry registry) {
        PortalStats stats = PortalStats.stats();
        int faces = 0;
        for (var group : registry.groups()) {
            faces += (group.twoWay() ? 2 : 1) * (group.twoSided() ? 2 : 1);
        }
        line(
            sender,
            "stats.groups",
            registry.groups()
                .size(),
            faces);
        line(sender, "stats.travel", stats.crossings(), stats.denied());
        line(sender, "stats.views", stats.viewers(), stats.watchedChunks(), traffic(stats.bytesSent()));
        line(sender, "stats.loading", stats.pendingLoads(), stats.retiringChunks());
        line(sender, "stats.tools", stats.waitingDoors(), stats.exitSearches(), stats.projectiles());
        times(sender, "stats.playerTime", PortalStats.playerTravel());
        times(sender, "stats.entityTime", PortalStats.entityTravel());
        times(sender, "stats.streamTime", PortalStats.streaming());
    }

    public static String milliseconds(long nanos) {
        return number(Math.round(nanos / 10_000.0) / 100.0);
    }

    private static void times(ICommandSender sender, String key, Summary summary) {
        if (summary.count() == 0) return;
        line(
            sender,
            key,
            summary.count(),
            milliseconds(summary.medianNanos()),
            milliseconds(summary.p95Nanos()),
            milliseconds(summary.maxNanos()));
    }

    public static void list(ICommandSender sender, PortalRegistry registry, int page) {
        var groups = new ArrayList<PortalGroup>();
        for (var group : registry.groups()) {
            if (!(sender instanceof EntityPlayer player) || registry.canEdit(player, group)) groups.add(group);
        }
        int pages = Math.max(1, (groups.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages) throw new CommandException("ipclassic.error.page", pages);
        line(sender, "list.title", page, pages, groups.size());
        for (int i = (page - 1) * PAGE_SIZE; i < Math.min(page * PAGE_SIZE, groups.size()); i++) {
            PortalGroup group = groups.get(i);
            var spec = group.primary();
            line(
                sender,
                "list.entry",
                PortalEdit.shortId(group),
                group.dimension(),
                point(spec.origin()),
                spec.targetDimension(),
                point(spec.exitOrigin()));
        }
    }

    private static ChatComponentTranslation toggle(boolean enabled) {
        return new ChatComponentTranslation(enabled ? "ipclassic.ui.on" : "ipclassic.ui.off");
    }

    public static void info(ICommandSender sender, PortalGroup group) {
        var spec = group.primary();
        var bounds = spec.shape()
            .bounds();
        line(
            sender,
            "info.id",
            group.id()
                .toString());
        line(
            sender,
            "info.path",
            group.dimension(),
            point(spec.origin()),
            spec.targetDimension(),
            point(spec.exitOrigin()));
        line(
            sender,
            "info.shape",
            spec.shape()
                .kind(),
            number(bounds.width()),
            number(bounds.height()),
            number(spec.scale()),
            number(
                Math.toDegrees(
                    spec.rotation()
                        .angle())),
            point(
                spec.rotation()
                    .axis()));
        if (spec.shape() instanceof FramelessShape door) line(
            sender,
            "info.frameless",
            door.range(),
            number(FramelessShape.ADMISSION * 100),
            toggle(door.mounted()),
            toggle(door.exitMounted()));
        if (spec.shape() instanceof AnnulusShape ring) line(sender, "info.ring", number(ring.innerRatio() * 100));
        if (spec.shape() instanceof CylinderShape cylinder) line(
            sender,
            "info.bend",
            number(Math.toDegrees(cylinder.angleRadians())),
            number(Math.abs(cylinder.radius())));
        line(
            sender,
            "info.flags",
            toggle(group.twoWay()),
            toggle(group.twoSided()),
            toggle(spec.hasFlag(PortalFlags.VISIBLE)),
            toggle(spec.hasFlag(PortalFlags.TELEPORTABLE)),
            toggle(spec.hasFlag(PortalFlags.INTERACTABLE)));
        line(
            sender,
            "info.access",
            toggle(spec.hasFlag(PortalFlags.PLAYER_SPECIFIC)),
            toggle(spec.hasFlag(PortalFlags.ROTATES_GRAVITY)),
            Integer.toHexString(spec.flags()));
        if (spec.owner() != null) line(
            sender,
            "info.owner",
            spec.owner()
                .toString());
        if (spec.hasFlag(PortalFlags.FRAME_BOUND)) line(sender, "error.frame");
    }
}
