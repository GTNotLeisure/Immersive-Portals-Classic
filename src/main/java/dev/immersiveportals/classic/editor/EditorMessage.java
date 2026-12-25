package dev.immersiveportals.classic.editor;

import java.util.Objects;
import java.util.UUID;

import net.minecraft.command.CommandException;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalAnchor.Transform;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.net.PortalNetwork;
import io.netty.buffer.ByteBuf;

public class EditorMessage implements IMessage {

    public enum Action {
        PLACE,
        SETUP,
        CANCEL,
        MOVE,
        DELETE,
        UPDATE,
        INFO,
        POINT,
        UNDO,
        GRAB
    }

    private Action action;
    private long stamp;
    private long gesture;
    private boolean moveOnly;
    private UUID id;
    private int version;
    private boolean atExit;
    private int x;
    private int y;
    private int z;
    private ForgeDirection face;
    private double width;
    private double height;
    private double scale;
    private int degrees;
    private int rotX;
    private int rotZ;
    private Transform placement = Transform.NONE;
    private int flags;
    private boolean twoWay;
    private boolean twoSided;
    private boolean flat;
    private WandState.Mode mode;
    private int grid;
    private WandState.Drag drag;
    private PortalPattern pattern;

    public EditorMessage() {}

    public EditorMessage(Action action, WandState state, PortalGroup group) {
        this.action = action;
        stamp = state.stamp();
        mode = state.mode();
        grid = state.grid();
        if (group != null) {
            id = group.id();
            version = version(group);
        }
    }

    public static EditorMessage place(WandState state, int x, int y, int z, ForgeDirection face) {
        return place(state, x, y, z, face, 0);
    }

    public static EditorMessage place(WandState state, int x, int y, int z, ForgeDirection face, int yawOffset) {
        return place(state, x, y, z, face, 0, yawOffset, 0);
    }

    public static EditorMessage place(WandState state, int x, int y, int z, ForgeDirection face, int rotX, int rotY,
        int rotZ) {
        return place(state, x, y, z, face, new Transform(rotX, rotY, rotZ, Vec3D.ZERO));
    }

    public static EditorMessage place(WandState state, int x, int y, int z, ForgeDirection face, Transform transform) {
        var message = new EditorMessage(Action.PLACE, state, null);
        message.x = x;
        message.y = y;
        message.z = z;
        message.face = face;
        message.placement = transform;
        return message;
    }

    public static EditorMessage point(WandState state, Transform transform) {
        var message = new EditorMessage(Action.POINT, state, null);
        if (state.mode() == WandState.Mode.COPY && state.selection() != null) message.placement = transform;
        return message;
    }

    /**
     * The gesture becomes the stack's stamp only after the server accepts the grab.
     */
    public static EditorMessage grab(WandState state, long gesture, boolean moveOnly) {
        var message = new EditorMessage(Action.GRAB, state, null);
        message.gesture = gesture;
        message.moveOnly = moveOnly;
        return message;
    }

    public static EditorMessage release(long gesture, boolean cancel) {
        var message = new EditorMessage();
        message.action = cancel ? Action.CANCEL : Action.POINT;
        message.stamp = gesture;
        return message;
    }

    public EditorMessage offset(double ox, double oy, double oz) {
        placement = new Transform(placement.rotX(), placement.rotY(), placement.rotZ(), new Vec3D(ox, oy, oz));
        return this;
    }

    public EditorMessage exit(boolean value) {
        atExit = value;
        return this;
    }

    public EditorMessage settings(double width, double height, boolean flat) {
        this.width = width;
        this.height = height;
        this.flat = flat;
        return this;
    }

    public EditorMessage tool(WandState.Mode mode, int grid) {
        this.mode = mode;
        this.grid = mode.grid(grid);
        return this;
    }

    public EditorMessage pattern(PortalPattern edit) {
        pattern = edit;
        return this;
    }

    public EditorMessage drag(WandState.Drag constraints) {
        drag = constraints;
        return this;
    }

    public EditorMessage properties(double scale, int degrees, int flags, boolean twoWay, boolean twoSided) {
        return properties(scale, 0, degrees, 0, flags, twoWay, twoSided);
    }

    public EditorMessage properties(double scale, int rotX, int rotY, int rotZ, int flags, boolean twoWay,
        boolean twoSided) {
        this.scale = scale;
        this.rotX = rotX;
        this.degrees = rotY;
        this.rotZ = rotZ;
        this.flags = flags;
        this.twoWay = twoWay;
        this.twoSided = twoSided;
        return this;
    }

    public static int version(PortalGroup group) {
        var spec = group.primary();
        return Objects.hash(
            group.dimension(),
            spec.origin(),
            spec.targetDimension(),
            spec.exitOrigin(),
            spec.orientation(),
            spec.rotation(),
            spec.owner(),
            spec.shape()
                .kind(),
            spec.shape(),
            spec.scale(),
            spec.flags(),
            group.twoWay(),
            group.twoSided());
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(action.ordinal())
            .writeLong(stamp);
        if (action == Action.PLACE) {
            out.writeInt(x)
                .writeInt(y)
                .writeInt(z)
                .writeByte(face.ordinal());
        }
        if (action == Action.PLACE || action == Action.POINT && !placement.equals(Transform.NONE)) {
            out.writeShort(placement.rotX())
                .writeShort(placement.rotY())
                .writeShort(placement.rotZ())
                .writeFloat(
                    (float) placement.offset()
                        .x())
                .writeFloat(
                    (float) placement.offset()
                        .y())
                .writeFloat(
                    (float) placement.offset()
                        .z());
        } else if (action == Action.GRAB) {
            out.writeLong(gesture)
                .writeBoolean(moveOnly);
        } else if (action == Action.SETUP) {
            out.writeDouble(width)
                .writeDouble(height)
                .writeBoolean(flat)
                .writeByte(mode.ordinal())
                .writeByte(grid);
            if (drag != null) out.writeByte(drag.code());
        } else if (action != Action.CANCEL && action != Action.POINT && action != Action.UNDO) {
            out.writeLong(id.getMostSignificantBits())
                .writeLong(id.getLeastSignificantBits())
                .writeInt(version);
            if (action == Action.MOVE) out.writeBoolean(atExit);
            if (action == Action.UPDATE) {
                out.writeDouble(width)
                    .writeDouble(height)
                    .writeDouble(scale)
                    .writeInt(rotX)
                    .writeInt(degrees)
                    .writeInt(rotZ)
                    .writeInt(flags);
                out.writeBoolean(twoWay)
                    .writeBoolean(twoSided);
                if (pattern != null) pattern.write(out);
            }
        }
    }

    @Override
    public void fromBytes(ByteBuf in) {
        action = null;
        placement = Transform.NONE;
        if (in.readableBytes() < 9) return;
        int code = in.readUnsignedByte();
        if (code >= Action.values().length) return;
        Action request = Action.values()[code];
        stamp = in.readLong();
        int expected = switch (request) {
            case PLACE -> in.readableBytes() == 31 ? 31 : 19;
            case SETUP -> in.readableBytes() == 20 ? 20 : 19;
            case POINT -> in.readableBytes() == 18 ? 18 : 0;
            case GRAB -> 9;
            case CANCEL, UNDO -> 0;
            case MOVE -> 21;
            case DELETE, INFO -> 20;
            case UPDATE -> Math.max(62, Math.min(62 + PortalPattern.MAX_BYTES, in.readableBytes()));
        };
        if (in.readableBytes() != expected) return;
        if (request == Action.PLACE) {
            x = in.readInt();
            y = in.readInt();
            z = in.readInt();
            int side = in.readUnsignedByte();
            if (side > ForgeDirection.UNKNOWN.ordinal()) return;
            face = ForgeDirection.getOrientation(side);
        }
        if (request == Action.PLACE || request == Action.POINT && in.isReadable()) {
            int pitch = in.readShort(), yaw = in.readShort(), roll = in.readShort();
            var delta = in.isReadable() ? new Vec3D(in.readFloat(), in.readFloat(), in.readFloat()) : Vec3D.ZERO;
            if (!delta.isFinite() || delta.maxAbsComponent() > Transform.MAX_OFFSET) return;
            placement = new Transform(pitch, yaw, roll, delta);
        } else if (request == Action.GRAB) {
            gesture = in.readLong();
            if (gesture == 0 || gesture == stamp) return;
            moveOnly = in.readBoolean();
        } else if (request == Action.SETUP) {
            width = in.readDouble();
            height = in.readDouble();
            if (!Double.isFinite(width) || !Double.isFinite(height)) return;
            flat = in.readBoolean();
            int type = in.readUnsignedByte();
            grid = in.readUnsignedByte();
            if (type >= WandState.Mode.values().length || !WandState.validGrid(grid)) return;
            mode = WandState.Mode.values()[type];
            if (in.isReadable()) {
                drag = WandState.Drag.decode(in.readUnsignedByte());
                if (drag == null) return;
            }
        } else if (request != Action.CANCEL && request != Action.POINT && request != Action.UNDO) {
            id = new UUID(in.readLong(), in.readLong());
            version = in.readInt();
            if (request == Action.MOVE) atExit = in.readBoolean();
            if (request == Action.UPDATE) {
                width = in.readDouble();
                height = in.readDouble();
                scale = in.readDouble();
                if (!Double.isFinite(width) || !Double.isFinite(height) || !Double.isFinite(scale)) return;
                rotX = in.readInt();
                degrees = in.readInt();
                rotZ = in.readInt();
                flags = in.readInt();
                twoWay = in.readBoolean();
                twoSided = in.readBoolean();
                if (in.isReadable()) {
                    pattern = PortalPattern.read(in);
                    if (pattern == null) return;
                }
            }
        }
        action = request;
    }

    public static class Handler implements IMessageHandler<EditorMessage, IMessage> {

        @Override
        public IMessage onMessage(EditorMessage message, MessageContext context) {
            if (context.side != Side.SERVER || message.action == null) return null;
            var handler = context.getServerHandler();
            var player = handler == null ? null : handler.playerEntity;
            if (player != null) PortalNetwork.enqueue(player, () -> message.apply(player));
            return null;
        }
    }

    private void apply(EntityPlayerMP player) {
        ItemStack stack = player.getHeldItem();
        if (!DoorTool.isTuner(stack) || !player.isEntityAlive()) return;
        WandState state = WandState.read(stack);
        if (action != Action.SETUP && state.stamp() != stamp) return;
        try {
            var registry = PortalRegistry.get(player.worldObj);
            PortalEdit.requirePermission(registry, player, null);
            if (state.pending() && (action == Action.MOVE || action == Action.DELETE
                || action == Action.UPDATE
                || action == Action.INFO)) {
                throw new CommandException("ipclassic.error.changed");
            }
            switch (action) {
                case PLACE -> place(player, registry, stack, state);
                case POINT -> WandInteraction.click(player, stack, state, placement);
                case GRAB -> WandInteraction.click(player, stack, state, Transform.NONE, gesture, moveOnly);
                case UNDO -> WandInteraction.undo(player, stack, state);
                case SETUP -> state
                    .settings(stack, width, height, flat, mode, grid, drag == null ? state.drag() : drag);
                case CANCEL -> {
                    state.clear(stack);
                    PortalEdit.notifyPlayer(player, "cancel");
                }
                default -> edit(player, registry, stack, state);
            }
            player.inventory.markDirty();
            player.inventoryContainer.detectAndSendChanges();
        } catch (CommandException ex) {
            error(player, ex.getMessage(), ex.getErrorOjbects());
        } catch (IllegalArgumentException ex) {
            error(player, "ipclassic.error.invalid", ex.getMessage());
        }
    }

    private static void error(EntityPlayerMP player, String key, Object... args) {
        var message = new ChatComponentTranslation(key, args);
        message.getChatStyle()
            .setColor(EnumChatFormatting.RED);
        player.addChatMessage(message);
    }

    private void edit(EntityPlayerMP player, PortalRegistry registry, ItemStack stack, WandState state) {
        var group = registry.find(id);
        if (group == null) throw new CommandException("ipclassic.error.missing");
        PortalEdit.requirePermission(registry, player, group);
        var nearby = registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
        var selected = PortalAnchor.select(player, nearby, false);
        if (version(group) != version || selected == null
            || !selected.group()
                .id()
                .equals(id)) {
            throw new CommandException("ipclassic.error.changed");
        }
        if (action == Action.INFO) {
            PortalReport.info(player, group);
        } else if (action == Action.DELETE) {
            PortalEdit.remove(player, group);
        } else {
            var edit = new PortalEdit(group);
            if (action == Action.MOVE) {
                state.startMove(stack, group, atExit);
                PortalEdit.notifyPlayer(player, "moving", PortalEdit.shortId(group));
            } else {
                edit.geometry(width, height, pattern, scale, rotX, degrees, rotZ);
                edit.setFlags(flags);
                edit.setTwoWay(twoWay);
                edit.setTwoSided(twoSided);
                edit.save(player);
            }
        }
    }

    private void place(EntityPlayerMP player, PortalRegistry registry, ItemStack stack, WandState state) {
        if (state.mode() != WandState.Mode.QUICK && state.move() == null) {
            throw new CommandException("ipclassic.error.changed");
        }
        double previewHeight = state.height();
        PortalEdit moving = null;
        var move = state.move();
        if (move != null) {
            PortalGroup group = registry.find(move.id());
            if (group == null) throw new CommandException("ipclassic.error.missing");
            PortalEdit.requirePermission(registry, player, group);
            if (move.version() != version(group)) throw new CommandException("ipclassic.error.changed");
            moving = new PortalEdit(group);
            var spec = group.primary();
            previewHeight = spec.shape()
                .bounds()
                .height() * (move.exit() ? spec.scale() : 1);
        }
        PortalAnchor anchor;
        if (face == ForgeDirection.UNKNOWN) {
            anchor = PortalAnchor.inFront(player, previewHeight, 3, state.flat(), 0, state.activeGrid());
        } else {
            double reach = Math.min(PortalAnchor.RANGE, player.theItemInWorldManager.getBlockReachDistance() + 1);
            if (player.getDistanceSq(x + 0.5, y + 0.5, z + 0.5) > reach * reach || !player.worldObj.blockExists(x, y, z)
                || !player.canPlayerEdit(x, y, z, face.ordinal(), stack)
                || !Protection.allowUse(player, player.getServerForPlayer(), x, y, z)) {
                throw new CommandException("ipclassic.error.block");
            }
            anchor = PortalAnchor.onBlock(player, x, y, z, face, previewHeight, state.flat(), 0, state.activeGrid());
        }
        WandInteraction.checkPoint(player, anchor.center());
        anchor = placement.apply(anchor);
        if (!placement.offset()
            .equals(Vec3D.ZERO)) WandInteraction.checkPoint(player, anchor.center());
        if (moving != null) {
            moving.place(move.exit(), anchor);
            moving.save(player);
        } else if (state.entry() == null) {
            state.start(stack, anchor);
            PortalEdit.notifyPlayer(player, "entry", anchor.dimension(), PortalReport.point(anchor.center()));
            player.worldObj.playSoundAtEntity(player, "random.orb", 0.3F, 1.1F);
            return;
        } else {
            PortalAnchor entry = state.entry();
            if (PortalAnchor.coincident(entry.dimension(), entry.center(), anchor.dimension(), anchor.center())) {
                throw new CommandException("ipclassic.error.overlap");
            }
            PortalEdit.create(
                player,
                entry,
                anchor.dimension(),
                anchor.center(),
                entry.through(anchor),
                state.width(),
                state.height(),
                true,
                true);
        }
        state.clear(stack);
        player.worldObj.playSoundAtEntity(player, "random.orb", 0.35F, 1.65F);
    }
}
