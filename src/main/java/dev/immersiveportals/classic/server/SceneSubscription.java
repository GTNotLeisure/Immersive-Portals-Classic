package dev.immersiveportals.classic.server;

import net.minecraft.entity.player.EntityPlayerMP;

import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.TerrainMessage;
import dev.immersiveportals.classic.server.SceneTickets.Column;

public class SceneSubscription {

    private final Column column;
    private final TerrainMessage[] sent = new TerrainMessage[16];
    private long revision;
    private int updates;
    private int pending;
    private int promised;
    private boolean announced;

    public SceneSubscription(Column column) {
        this.column = column;
        revision = column.revision();
        var storage = column.chunk()
            .getBlockStorageArray();
        for (int y = 0; y < 16; y++) {
            if (storage[y] != null) pending |= 1 << y;
        }
    }

    public Column column() {
        return column;
    }

    public boolean prepared(int section) {
        if (!announced || section < 0 || section >= sent.length) return false;
        int dirty = revision == column.revision() ? 0 : column.changes(revision);
        return ((pending | updates | promised | dirty) & nearby(section)) == 0;
    }

    public static int nearby(int focusY) {
        int center = 1 << focusY;
        return (center | center << 1 | center >>> 1) & 0xFFFF;
    }

    /**
     * A separate allowance keeps the floor, eye level and ceiling responsive during terrain streaming.
     */
    public boolean sendVisible(EntityPlayerMP player, int focusY) {
        collect();
        if (sendOne(player, focusY, (pending | updates) & nearby(focusY))) return true;
        /*
         * A landing in open air still needs an announced column. Use the nearest real section when available.
         */
        return !announced && sendNext(player, focusY);
    }

    public boolean sendNext(EntityPlayerMP player, int focusY) {
        collect();
        // Drain this batch even when one machine invalidates its section on every tick.
        if (pending == 0) {
            pending = updates;
            updates = 0;
        }
        if (sendOne(player, focusY, pending)) return true;
        // An entire advertised batch can become empty while newer changes are waiting.
        if (updates != 0) {
            pending = updates;
            updates = 0;
            if (sendOne(player, focusY, pending)) return true;
        }
        if (announced) return false;
        // An empty column still carries sky and entity state.
        send(player, focusY);
        return true;
    }

    private void collect() {
        if (revision == column.revision()) return;
        updates |= column.changes(revision);
        revision = column.revision();
    }

    private boolean sendOne(EntityPlayerMP player, int focusY, int mask) {
        while (mask != 0) {
            int y = closest(focusY, mask);
            int bit = 1 << y;
            mask &= ~bit;
            pending &= ~bit;
            updates &= ~bit;
            var storage = column.chunk()
                .getBlockStorageArray()[y];
            if (storage == null && sent[y] == null && (promised & bit) == 0) continue;
            // Capturing and comparing a snapshot also consumes the tick budget.
            send(player, y);
            return true;
        }
        return false;
    }

    private void send(EntityPlayerMP player, int y) {
        var packet = column.section(y);
        var previous = sent[y];
        if (packet.sameContents(previous)) return;
        // A newly allocated air section may still have the dimension's default light everywhere.
        int bit = 1 << y;
        if (previous == null && !packet.hasData() && (promised & bit) == 0 && (announced || (pending | updates) != 0))
            return;
        sent[y] = packet;
        if (!announced) {
            var storage = column.chunk()
                .getBlockStorageArray();
            for (int mask = (pending | updates) & ~bit; mask != 0; mask &= mask - 1) {
                int other = Integer.numberOfTrailingZeros(mask);
                if (storage[other] != null && !storage[other].isEmpty()) promised |= 1 << other;
            }
            packet = packet.startColumn(promised);
        }
        // Even a section cleared before its first send must explicitly retire the advertised height.
        promised &= ~bit;
        PortalNetwork.send(packet, player);
        PortalStats.sent(packet.size());
        announced = true;
    }

    public static int closest(int center, int mask) {
        int upper = mask & (-1 << center);
        int lower = mask & ~upper;
        int above = Integer.numberOfTrailingZeros(upper);
        int below = 31 - Integer.numberOfLeadingZeros(lower);
        return below >= 0 && center - below <= above - center ? below : above;
    }
}
