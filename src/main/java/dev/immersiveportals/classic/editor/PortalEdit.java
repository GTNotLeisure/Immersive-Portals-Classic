package dev.immersiveportals.classic.editor;

import java.util.UUID;

import net.minecraft.command.CommandException;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;

public class PortalEdit {

    public static final double MIN_SIZE = 0.25;
    public static final int EDITABLE_FLAGS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE
        | PortalFlags.INTERACTABLE
        | PortalFlags.ROTATES_GRAVITY
        | PortalFlags.PLAYER_SPECIFIC
        | PortalFlags.EDGE_FLOW
        | PortalFlags.FLIP_BACKFACE
        | PortalEdge.MASK;

    private final PortalSpec original;
    private int dimension;
    private int destination;
    private Vec3D origin;
    private Vec3D exit;
    private Quat orientation;
    private Quat rotation;
    private Shape2D shape;
    private double scale;
    private int flags;
    private boolean twoWay;
    private boolean twoSided;

    public PortalEdit(PortalGroup group) {
        original = group.primary();
        if (original.hasFlag(PortalFlags.FRAME_BOUND)) throw new CommandException("ipclassic.error.frame");
        dimension = group.dimension();
        destination = Integer.parseInt(original.targetDimension());
        origin = original.origin();
        exit = original.exitOrigin();
        orientation = original.orientation();
        rotation = original.rotation();
        shape = original.shape();
        scale = original.scale();
        flags = original.flags();
        twoWay = group.twoWay();
        twoSided = group.twoSided();
    }

    public static void requirePermission(PortalRegistry registry, EntityPlayer player, PortalGroup group) {
        if (!registry.canEdit(player, group)) throw new CommandException("ipclassic.error.permission");
    }

    public static void checkSize(double width, double height, double scale) {
        double max = PortalGroup.MAX_SIZE / Math.max(1, scale);
        if (!(scale >= 1 / PortalGroup.MAX_SCALE && scale <= PortalGroup.MAX_SCALE)) {
            throw new CommandException("ipclassic.error.scale");
        }
        if (!(width >= MIN_SIZE && width <= max && height >= MIN_SIZE && height <= max)) {
            throw new CommandException("ipclassic.error.size");
        }
    }

    public static void checkPosition(int dimension, Vec3D center) {
        if (!DimensionManager.isDimensionRegistered(dimension)) {
            throw new CommandException("ipclassic.error.dimension", dimension);
        }
        if (!center.isFinite() || center.y() < 0
            || center.y() > 256
            || Math.abs(center.x()) > 29999000
            || Math.abs(center.z()) > 29999000) {
            throw new CommandException("ipclassic.error.position");
        }
    }

    public static PortalGroup create(EntityPlayer player, PortalAnchor entry, int destination, Vec3D exit,
        Quat rotation, double width, double height, boolean twoWay, boolean twoSided) {
        PortalRegistry registry = PortalRegistry.get(player.worldObj);
        requirePermission(registry, player, null);
        checkSize(width, height, 1);
        checkPosition(entry.dimension(), entry.center());
        checkPosition(destination, exit);
        PortalSpec spec = new PortalSpec(
            UUID.randomUUID(),
            GroupRole.PRIMARY,
            entry.center(),
            entry.frame()
                .orientation(),
            RectShape.centered(width, height),
            Integer.toString(destination),
            exit,
            rotation,
            1,
            PortalFlags.DEFAULTS,
            player.getUniqueID());
        return register(player, new PortalGroup(entry.dimension(), spec, twoWay, twoSided));
    }

    public static PortalGroup register(EntityPlayer player, PortalGroup group) {
        var registry = PortalRegistry.get(player.worldObj);
        requirePermission(registry, player, null);
        var spec = group.primary();
        if (!player.getUniqueID()
            .equals(spec.owner()) || spec.hasFlag(PortalFlags.FRAME_BOUND)) {
            throw new CommandException("ipclassic.error.permission");
        }
        registry.create(group);
        EditHistory.record(player, null, group);
        notifyPlayer(player, "created", shortId(group));
        return group;
    }

    public static String shortId(PortalGroup group) {
        return group.id()
            .toString()
            .substring(0, 8);
    }

    public static void notifyPlayer(EntityPlayer player, String key, Object... args) {
        var message = new ChatComponentTranslation("ipclassic.message." + key, args);
        message.getChatStyle()
            .setColor(EnumChatFormatting.AQUA);
        player.addChatMessage(message);
    }

    public static void remove(EntityPlayer player, PortalGroup group) {
        PortalRegistry registry = PortalRegistry.get(player.worldObj);
        requirePermission(registry, player, group);
        if (!registry.remove(group.id())) throw new CommandException("ipclassic.error.missing");
        EditHistory.record(player, group, null);
        notifyPlayer(player, "removed", shortId(group), (group.twoWay() ? 2 : 1) * (group.twoSided() ? 2 : 1));
    }

    public void move(boolean atExit, int dim, Vec3D point) {
        checkPosition(dim, point);
        if (atExit) {
            destination = dim;
            exit = point;
        } else {
            dimension = dim;
            origin = point;
        }
    }

    public void place(boolean atExit, PortalAnchor anchor) {
        Vec3D opposite = atExit ? origin : exit;
        int otherDimension = atExit ? dimension : destination;
        if (PortalAnchor.coincident(anchor.dimension(), anchor.center(), otherDimension, opposite)) {
            throw new CommandException("ipclassic.error.overlap");
        }
        move(atExit, anchor.dimension(), anchor.center());
        if (atExit) {
            rotation = anchor.frame()
                .reversed()
                .orientation()
                .mul(orientation.inverse());
        } else {
            orient(
                anchor.frame()
                    .orientation());
        }
    }

    /**
     * Turning the entrance must keep the exit facing its previous direction.
     */
    public void orient(Quat newOrientation) {
        rotation = rotation.mul(orientation)
            .mul(newOrientation.inverse());
        orientation = newOrientation;
    }

    public void setRotation(Quat value) {
        rotation = value;
    }

    public void resize(double width, double height) {
        var bounds = shape.bounds();
        if (width != bounds.width() || height != bounds.height()) {
            checkSize(width, height, 1);
            shape = shape.scaled(width / bounds.width(), height / bounds.height());
        }
    }

    public void reshape(PortalPattern pattern) {
        shape = pattern.reshape(shape);
    }

    public void geometry(double width, double height, PortalPattern pattern, double factor, int rotX, int yaw,
        int rotZ) {
        if (width >= MIN_SIZE && height >= MIN_SIZE) resize(width, height);
        if (pattern != null) reshape(pattern);
        if (factor > 0) setScale(factor);
        var delta = Quat.axisAngleDegrees(Vec3D.UNIT_Y, yaw % 360)
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_X, rotX % 360))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Z, rotZ % 360));
        setRotation(delta.mul(original.rotation()));
    }

    public void setScale(double value) {
        scale = value;
    }

    public void setTwoWay(boolean value) {
        twoWay = value;
    }

    public void setTwoSided(boolean value) {
        twoSided = value;
    }

    public void setFlags(int values) {
        flags = (flags & ~EDITABLE_FLAGS) | (values & EDITABLE_FLAGS);
    }

    public void save(EntityPlayer player) {
        PortalRegistry registry = PortalRegistry.get(player.worldObj);
        PortalGroup group = registry.find(original.group());
        if (group == null) throw new CommandException("ipclassic.error.missing");
        requirePermission(registry, player, group);
        if (group.primary() != original) throw new CommandException("ipclassic.error.changed");
        checkSize(
            shape.bounds()
                .width(),
            shape.bounds()
                .height(),
            scale);
        if (PortalFlags.has(flags, PortalFlags.PLAYER_SPECIFIC) && original.owner() == null) {
            throw new CommandException("ipclassic.error.owner");
        }
        if (original.hasFlag(PortalFlags.MIRROR)) {
            if (twoWay || PortalFlags.has(flags, PortalFlags.TELEPORTABLE))
                throw new CommandException("ipclassic.error.mirrorTravel");
            if (((original.flags() ^ flags) & (PortalFlags.INTERACTABLE | PortalFlags.FLIP_BACKFACE)) != 0)
                throw new CommandException("ipclassic.error.mirrorOption");
        }
        registry.replace(new PortalGroup(dimension, specification(), twoWay, twoSided));
        EditHistory.record(player, group, registry.find(group.id()));
        notifyPlayer(player, "updated", shortId(group));
    }

    public PortalSpec specification() {
        return new PortalSpec(
            original.group(),
            original.role(),
            origin,
            orientation,
            shape,
            Integer.toString(destination),
            exit,
            rotation,
            scale,
            flags,
            original.owner());
    }
}
