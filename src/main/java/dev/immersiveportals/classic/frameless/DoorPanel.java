package dev.immersiveportals.classic.frameless;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import io.netty.buffer.ByteBuf;

public record DoorPanel(long token, UUID id, DoorSite site, DoorSite other, DoorSettings settings, boolean reverse,
    List<Destination> worlds, List<Partner> partners) {

    public static final int MAX_WORLDS = 256;
    public static final int MAX_PARTNERS = 4;
    private static final int EXTENDED_COUNT = 255;

    public record Destination(int dimension, boolean available) {}

    public record Partner(UUID id, DoorSite site, DoorSettings settings) {}

    public DoorPanel {
        if (worlds.isEmpty() || worlds.size() > MAX_WORLDS || partners.size() > worlds.size() * MAX_PARTNERS)
            throw new IllegalArgumentException("Invalid destination count");
        var counts = new HashMap<Integer, Integer>();
        for (var world : worlds) {
            if (counts.put(world.dimension(), world.available() ? 0 : MAX_PARTNERS) != null)
                throw new IllegalArgumentException("Duplicate destination");
        }
        var ids = new HashSet<UUID>();
        for (var partner : partners) {
            int dim = partner.site()
                .dimension();
            if (partner.id() == null || !ids.add(partner.id())
                || partner.id()
                    .equals(id)
                || counts.getOrDefault(dim, MAX_PARTNERS) >= MAX_PARTNERS)
                throw new IllegalArgumentException("Invalid door candidate");
            counts.put(dim, counts.get(dim) + 1);
        }
        worlds = List.copyOf(worlds);
        partners = List.copyOf(partners);
    }

    public boolean tuning() {
        return id != null;
    }

    public boolean linked() {
        return other != null;
    }

    public boolean localOptions(int destination) {
        return !tuning() && destination == site.dimension();
    }

    /*
     * Keep preferences on the Anchor, applying its local options only to a new same-world placement.
     */
    public DoorSettings effective(int destination, DoorSettings requested) {
        if (tuning() || localOptions(destination) || !requested.pair() && !requested.border()) return requested;
        return new DoorSettings(requested.width(), requested.height(), requested.range(), false, false);
    }

    public static UUID uuid(ByteBuf in) {
        return in.readBoolean() ? new UUID(in.readLong(), in.readLong()) : null;
    }

    public static void uuid(ByteBuf out, UUID id) {
        out.writeBoolean(id != null);
        if (id != null) out.writeLong(id.getMostSignificantBits())
            .writeLong(id.getLeastSignificantBits());
    }

    public void write(ByteBuf out) {
        out.writeLong(token);
        uuid(out, id);
        site.write(out);
        out.writeBoolean(other != null);
        if (other != null) other.write(out);
        settings.write(out);
        out.writeBoolean(reverse)
            .writeShort(worlds.size());
        for (var world : worlds) out.writeInt(world.dimension())
            .writeBoolean(world.available());
        if (partners.size() >= EXTENDED_COUNT) out.writeByte(EXTENDED_COUNT)
            .writeShort(partners.size());
        else out.writeByte(partners.size());
        for (var partner : partners) {
            uuid(out, partner.id());
            partner.site()
                .write(out);
            partner.settings()
                .write(out);
        }
    }

    public static DoorPanel read(ByteBuf in) {
        long token = in.readLong();
        UUID id = uuid(in);
        var site = DoorSite.read(in);
        var other = in.readBoolean() ? DoorSite.read(in) : null;
        var settings = DoorSettings.read(in);
        boolean reverse = in.readBoolean();
        int count = in.readUnsignedShort();
        if (count < 1 || count > MAX_WORLDS) throw new IllegalArgumentException("Invalid destination count");
        var worlds = new ArrayList<Destination>(count);
        for (int i = 0; i < count; i++) worlds.add(new Destination(in.readInt(), in.readBoolean()));
        int size = in.readUnsignedByte();
        if (size == EXTENDED_COUNT) size = in.readUnsignedShort();
        if (size > count * MAX_PARTNERS) throw new IllegalArgumentException("Too many door candidates");
        var partners = new ArrayList<Partner>(size);
        for (int i = 0; i < size; i++) partners.add(new Partner(uuid(in), DoorSite.read(in), DoorSettings.read(in)));
        return new DoorPanel(token, id, site, other, settings, reverse, worlds, partners);
    }
}
