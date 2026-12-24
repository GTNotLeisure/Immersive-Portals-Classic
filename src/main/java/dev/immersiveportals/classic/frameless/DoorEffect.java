package dev.immersiveportals.classic.frameless;

import java.util.HashSet;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.MathHelper;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.server.PortalStreaming;
import io.netty.buffer.ByteBuf;

public class DoorEffect implements IMessage {

    public enum Phase {
        WAIT,
        OPEN,
        CLOSE,
        FADE,
        FAILURE,
        FIRST,
        SECOND,
        CANCEL,
        HIT_FIRST,
        HIT_SECOND,
        MISS_FIRST,
        MISS_SECOND
    }

    public record Flight(int entity, Vec3D start, Vec3D impact, int duration, int delay, boolean terminal) {

        public Flight(int entity, Vec3D start, Vec3D impact, int duration) {
            this(entity, start, impact, duration, 0, true);
        }
    }

    public record Event(Phase phase, UUID id, DoorSite site, DoorSettings settings, boolean centered, Flight flight,
        boolean owned) {

        public Event(Phase phase, UUID id, DoorSite site, DoorSettings settings, boolean centered, Flight flight) {
            this(phase, id, site, settings, centered, flight, false);
        }
    }

    private Event event;

    public DoorEffect() {}

    public DoorEffect(Event event) {
        this.event = event;
    }

    public static void emit(DoorEndpoint door, Phase phase) {
        emit(door, phase, null);
    }

    public static void emit(DoorEndpoint door, Phase phase, Flight flight) {
        send(door, phase, flight, null);
    }

    public static void linked(DoorEndpoint door, Phase phase, PortalGroup group) {
        send(door, phase, null, group);
    }

    private static void send(DoorEndpoint door, Phase phase, Flight flight, PortalGroup group) {
        var site = door.site();
        var center = site.base();
        var packet = new DoorEffect(new Event(phase, door.id(), site, door.settings(), door.centered(), flight));
        var observers = PortalStreaming.observers();
        var column = new ColumnPos(site.dimension(), site.x() >> 4, site.z() >> 4);
        for (EntityPlayerMP player : MinecraftServer.getServer()
            .getConfigurationManager().playerEntityList) {
            if (!door.visibleTo(player.getUniqueID()) || group != null && !group.visibleTo(player.getUniqueID()))
                continue;
            boolean owned = player.getUniqueID()
                .equals(door.owner());
            boolean local = player.dimension == site.dimension()
                && player.getDistanceSq(center.x(), center.y(), center.z()) <= 128 * 128;
            if (!owned && !local && (observers == null || !observers.watches(player, column))) continue;
            PortalNetwork
                .send(
                    owned && phase == Phase.WAIT ? new DoorEffect(
                        new Event(phase, door.id(), site, door.settings(), door.centered(), null, true)) : packet,
                    player);
        }
    }

    public static void refresh(DoorLedger ledger, int tick) {
        for (EntityPlayerMP player : MinecraftServer.getServer()
            .getConfigurationManager().playerEntityList) {
            if (Math.floorMod(tick - player.getEntityId(), 40) != 0) continue;
            var sent = new HashSet<UUID>();
            ledger.nearby(
                player.dimension,
                MathHelper.floor_double(player.posX),
                MathHelper.floor_double(player.posZ),
                129,
                door -> {
                    var center = door.site()
                        .base();
                    if (door.visibleTo(player.getUniqueID())
                        && player.getDistanceSq(center.x(), center.y(), center.z()) <= 128 * 128
                        && sent.add(door.id())) refresh(player, door);
                    return false;
                });
            var observers = PortalStreaming.observers();
            if (observers == null) continue;
            var scanned = new HashSet<ColumnPos>();
            for (var exit : observers.exits(player)) {
                if (!scanned.add(exit)) continue;
                ledger.nearby(exit.dimension(), (exit.x() << 4) + 8, (exit.z() << 4) + 8, 136, door -> {
                    var site = door.site();
                    if (!door.visibleTo(player.getUniqueID()) || sent.contains(door.id())
                        || !observers.watches(player, new ColumnPos(site.dimension(), site.x() >> 4, site.z() >> 4)))
                        return false;
                    sent.add(door.id());
                    refresh(player, door);
                    return false;
                });
            }
        }
    }

    private static void refresh(EntityPlayerMP player, DoorEndpoint door) {
        PortalNetwork.send(
            new DoorEffect(
                new Event(
                    Phase.WAIT,
                    door.id(),
                    door.site(),
                    door.settings(),
                    door.centered(),
                    null,
                    player.getUniqueID()
                        .equals(door.owner()))),
            player);
    }

    private static Vec3D point(ByteBuf in) {
        var p = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
        if (!p.isFinite() || p.maxAbsComponent() > 30000000) throw new IllegalArgumentException("Invalid shot");
        return p;
    }

    private static void point(ByteBuf out, Vec3D point) {
        out.writeDouble(point.x())
            .writeDouble(point.y())
            .writeDouble(point.z());
    }

    @Override
    public void fromBytes(ByteBuf in) {
        int code = in.readUnsignedByte();
        if (code >= Phase.values().length) throw new IllegalArgumentException("Unknown formation state");
        var phase = Phase.values()[code];
        var id = DoorPanel.uuid(in);
        var site = DoorSite.read(in);
        var settings = DoorSettings.read(in);
        int flags = in.readUnsignedByte();
        if (flags > 3 || flags > 1 && phase != Phase.WAIT) throw new IllegalArgumentException("Invalid door flags");
        boolean centered = (flags & 1) != 0;
        Flight flight = null;
        if (phase == Phase.FIRST || phase == Phase.SECOND) {
            int source = in.readInt();
            var start = point(in);
            var impact = point(in);
            int duration = in.readUnsignedByte();
            flight = in.isReadable()
                ? new Flight(source, start, impact, duration, in.readUnsignedByte(), in.readBoolean())
                : new Flight(source, start, impact, duration);
            if (flight.duration() < 1 || flight.delay() + flight.duration() > 250
                || flight.start()
                    .distanceSquaredTo(flight.impact()) > 260 * 260)
                throw new IllegalArgumentException("Invalid flight");
        }
        if (id == null || in.isReadable()) throw new IllegalArgumentException("Invalid formation data");
        event = new Event(phase, id, site, settings, centered, flight, (flags & 2) != 0);
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeByte(event.phase.ordinal());
        DoorPanel.uuid(out, event.id);
        event.site.write(out);
        event.settings.write(out);
        out.writeByte((event.centered ? 1 : 0) | (event.phase == Phase.WAIT && event.owned ? 2 : 0));
        if (event.flight != null) {
            out.writeInt(event.flight.entity);
            point(out, event.flight.start);
            point(out, event.flight.impact);
            out.writeByte(event.flight.duration);
            if (event.flight.delay() != 0 || !event.flight.terminal()) out.writeByte(event.flight.delay())
                .writeBoolean(event.flight.terminal());
        }
    }

    public static class Handler implements IMessageHandler<DoorEffect, IMessage> {

        @Override
        public IMessage onMessage(DoorEffect message, MessageContext context) {
            ClientPortals.enqueue(context, () -> FormationEffects.receive(message.event));
            return null;
        }
    }
}
