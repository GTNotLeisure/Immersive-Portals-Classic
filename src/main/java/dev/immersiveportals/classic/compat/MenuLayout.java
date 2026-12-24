package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.Map;

import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;

import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;

public class MenuLayout {

    private MenuLayout() {}

    /*
     * Match native widget keys, actions and slots before the client binds its window.
     */
    public static long signature(Container menu, String panel, Map<?, ?> handlers, Map<?, ?> actions) {
        var hash = Hashing.murmur3_128()
            .newHasher();
        text(hash, panel);
        hash.putInt(menu.inventorySlots.size());
        for (var value : menu.inventorySlots) {
            var slot = (Slot) value;
            text(
                hash,
                slot.getClass()
                    .getName());
            hash.putInt(slot.slotNumber)
                .putInt(slot.getSlotIndex());
        }
        append(hash, handlers);
        append(hash, actions);
        return hash.hash()
            .asLong();
    }

    private static void append(Hasher hash, Map<?, ?> entries) {
        hash.putInt(entries.size());
        var keys = new ArrayList<>(entries.entrySet());
        keys.sort(
            (a, b) -> a.getKey()
                .toString()
                .compareTo(
                    b.getKey()
                        .toString()));
        for (var entry : keys) {
            text(
                hash,
                entry.getKey()
                    .toString());
            text(
                hash,
                entry.getValue()
                    .getClass()
                    .getName());
        }
    }

    private static void text(Hasher hash, String value) {
        hash.putInt(value.length())
            .putUnencodedChars(value);
    }
}
