package dev.immersiveportals.classic.net;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.entity.DataWatcher;
import net.minecraft.entity.DataWatcher.WatchableObject;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityHanging;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityPainting;
import net.minecraft.entity.item.EntityPainting.EnumArt;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.registry.IEntityAdditionalSpawnData;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class SceneAppearance {

    public interface Watcher {

        public void ipclassic$refreshAppearance();
    }

    public interface Animator {

        public void ipclassic$animateAppearance();
    }

    private static final int MAX_STATE = 8192;
    private static final int MAX_SCENE = 24576;
    private static final int REFRESH = 25;
    private static final int EQUIPMENT = 1;
    private static final int HANGING = 2;
    private static final int PAINTING = 4;
    private static final int SPAWN = 8;
    private static final Set<Class<?>> FAILED = new HashSet<>();
    private final int index;
    private final byte[] state;

    private SceneAppearance(int index, byte[] state) {
        this.index = index;
        this.state = state;
    }

    private record Stack(Item item, int count, int damage, NBTTagCompound tag) {

        private static NBTTagCompound visibleTag(ItemStack stack) {
            var item = stack.getItem();
            return item.isDamageable() || item.getShareTag() ? stack.stackTagCompound : null;
        }

        private Stack(ItemStack stack) {
            this(stack.getItem(), stack.stackSize, stack.getItemDamage(), copy(visibleTag(stack)));
        }

        private static NBTTagCompound copy(NBTTagCompound tag) {
            return tag == null ? null : (NBTTagCompound) tag.copy();
        }

        private boolean same(ItemStack stack) {
            return item == stack.getItem() && count == stack.stackSize
                && damage == stack.getItemDamage()
                && Objects.equals(tag, visibleTag(stack));
        }
    }

    private static class Sent {

        private int seen;
        private int sent;
        private Class<?> type;
        private Object[] values;
        private int[] keys;
        private int anchorX;
        private int anchorY;
        private int anchorZ;
        private int direction;
        private EnumArt art;

        private boolean positioned(Entity entity) {
            return !(entity instanceof EntityHanging hanging)
                || anchorX == hanging.field_146063_b && anchorY == hanging.field_146064_c
                    && anchorZ == hanging.field_146062_d
                    && direction == hanging.hangingDirection
                    && (!(entity instanceof EntityPainting painting) || painting.art == art);
        }

        private void position(Entity entity) {
            if (!(entity instanceof EntityHanging hanging)) return;
            anchorX = hanging.field_146063_b;
            anchorY = hanging.field_146064_c;
            anchorZ = hanging.field_146062_d;
            direction = hanging.hangingDirection;
            art = entity instanceof EntityPainting painting ? painting.art : null;
        }

        private static int key(WatchableObject field) {
            return field.getDataValueId() << 8 | field.getObjectType();
        }

        private static Object copy(Object value) {
            if (value instanceof ItemStack stack) return new Stack(stack);
            if (value instanceof ChunkCoordinates pos) return new ChunkCoordinates(pos);
            return value;
        }

        private static boolean same(Object previous, Object value) {
            if (previous instanceof Stack stack) return value instanceof ItemStack live && stack.same(live);
            return Objects.equals(previous, value);
        }

        private boolean unchanged(List<WatchableObject> fields, ItemStack[] hands) {
            if (keys == null || keys.length != fields.size()) return false;
            for (int i = 0; i < fields.size(); i++) {
                var field = fields.get(i);
                if (keys[i] != key(field) || !same(values[i], field.getObject())) return false;
            }
            if (hands != null) for (int i = 0; i < hands.length; i++) {
                if (!same(values[keys.length + i], hands[i])) return false;
            }
            return true;
        }

        private void remember(List<WatchableObject> fields, ItemStack[] equipment) {
            int count = fields.size();
            int slots = count + (equipment == null ? 0 : equipment.length);
            if (keys == null || keys.length != count || values.length != slots) {
                keys = new int[count];
                values = new Object[slots];
            }
            for (int i = 0; i < count; i++) {
                var field = fields.get(i);
                keys[i] = key(field);
                if (!same(values[i], field.getObject())) values[i] = copy(field.getObject());
            }
            if (equipment != null) for (int i = 0; i < equipment.length; i++) {
                if (!same(values[count + i], equipment[i])) values[count + i] = copy(equipment[i]);
            }
        }
    }

    public static class Sender {

        private final Map<Integer, Sent> previous = new HashMap<>();
        private final byte[] scratch = new byte[MAX_STATE];
        private final ItemStack[] equipment = new ItemStack[5];
        private int round;
        private int cursor;

        public void forget(int id) {
            previous.remove(id);
        }

        public List<SceneAppearance> capture(WorldServer world, List<Actor> actors) {
            round++;
            if (actors.isEmpty()) {
                previous.clear();
                return List.of();
            }
            int budget = MAX_SCENE;
            List<SceneAppearance> result = null;
            var buffer = new PacketBuffer(Unpooled.wrappedBuffer(scratch));
            try {
                int start = cursor % actors.size();
                boolean postponed = false;
                for (int i = 0; i < actors.size(); i++) {
                    int index = (start + i) % actors.size();
                    var actor = actors.get(index);
                    var entity = world.getEntityByID(actor.id());
                    if (entity == null || entity.isDead || entity.worldObj != world) continue;
                    var sent = previous.computeIfAbsent(actor.id(), ignored -> new Sent());
                    if (sent.seen == round) continue;
                    sent.seen = round;
                    var appearance = capture(entity, sent, index, buffer, false, budget, true);
                    if (appearance == null) {
                        if (!postponed && buffer.writerIndex() + 3 > budget) {
                            cursor = index;
                            postponed = true;
                        }
                        continue;
                    }
                    budget -= appearance.state.length + 3;
                    if (result == null) result = new ArrayList<>();
                    result.add(appearance);
                }
            } finally {
                buffer.release();
            }
            previous.values()
                .removeIf(sent -> sent.seen != round);
            return result == null ? List.of() : result;
        }

        /** Send the appearance atomically with the first pose, even between scheduled scene samples. */
        public List<SceneAppearance> arrival(Entity entity) {
            return single(entity, true);
        }

        /*
         * Menu slots synchronize separately. Do not invoke a mod's arbitrary spawn serializer for an inventory view.
         */
        protected List<SceneAppearance> menu(Entity entity) {
            return single(entity, false);
        }

        private List<SceneAppearance> single(Entity entity, boolean spawn) {
            var buffer = new PacketBuffer(Unpooled.wrappedBuffer(scratch));
            try {
                var sent = previous.computeIfAbsent(entity.getEntityId(), ignored -> new Sent());
                var entry = capture(entity, sent, 0, buffer, true, MAX_SCENE, spawn);
                return entry == null ? List.of() : List.of(entry);
            } finally {
                buffer.release();
            }
        }

        private SceneAppearance capture(Entity entity, Sent sent, int index, PacketBuffer buffer, boolean force,
            int budget, boolean spawn) {
            buffer.clear();
            try {
                boolean refresh = force || sent.type != entity.getClass() || round - sent.sent >= REFRESH;
                List<WatchableObject> fields = entity.getDataWatcher()
                    .getAllWatched();
                if (fields == null) fields = List.of();
                ItemStack[] slots = null;
                if (entity instanceof EntityLivingBase living) {
                    slots = equipment;
                    for (int i = 0; i < slots.length; i++) slots[i] = living.getEquipmentInSlot(i);
                }
                if (!refresh && sent.positioned(entity) && sent.unchanged(fields, slots)) return null;
                int flags = (slots != null ? EQUIPMENT : 0) | (entity instanceof EntityHanging ? HANGING : 0)
                    | (entity instanceof EntityPainting ? PAINTING : 0);
                buffer.writeByte(flags);
                DataWatcher.writeWatchedListToPacketBuffer(fields, buffer);
                if (slots != null) for (var stack : slots) buffer.writeItemStackToBuffer(stack);
                if (entity instanceof EntityHanging hanging) {
                    buffer.writeInt(hanging.field_146063_b)
                        .writeInt(hanging.field_146064_c)
                        .writeInt(hanging.field_146062_d)
                        .writeByte(hanging.hangingDirection);
                    if (entity instanceof EntityPainting painting) buffer.writeShort(painting.art.ordinal());
                }
                if (spawn && refresh && entity instanceof IEntityAdditionalSpawnData extra) {
                    appendSpawnData(entity, extra, buffer);
                }
                int size = buffer.writerIndex();
                if (size + 3 > budget) return null;
                sent.remember(fields, slots);
                sent.position(entity);
                sent.type = entity.getClass();
                if (refresh) sent.sent = round;
                return new SceneAppearance(index, Arrays.copyOf(scratch, size));
            } catch (IOException | RuntimeException | LinkageError failure) {
                sent.type = null;
                buffer.clear();
                warn(entity, failure);
                return null;
            } finally {
                if (entity instanceof EntityLivingBase) Arrays.fill(equipment, null);
            }
        }

        private static void appendSpawnData(Entity entity, IEntityAdditionalSpawnData extra, PacketBuffer buffer) {
            int remaining = buffer.writableBytes();
            if (remaining == 0) return;
            // A mod may rewind its buffer or use absolute indices. It must not be able to overwrite the watcher.
            var payload = Unpooled.buffer(Math.min(128, remaining), remaining);
            try {
                extra.writeSpawnData(Unpooled.unreleasableBuffer(payload));
                buffer.writeBytes(payload, 0, payload.writerIndex());
                buffer.setByte(0, buffer.getByte(0) | SPAWN);
            } catch (RuntimeException | LinkageError failure) {
                warn(entity, failure);
            } finally {
                payload.release();
            }
        }
    }

    private static void warn(Entity entity, Throwable failure) {
        synchronized (FAILED) {
            if (FAILED.add(entity.getClass())) ImmersivePortals.LOG.warn(
                "Skipping unsupported appearance data for {}",
                entity.getClass()
                    .getName(),
                failure);
        }
    }

    public static void write(ByteBuf out, List<SceneAppearance> updates) {
        if (updates.isEmpty()) return;
        out.writeByte(updates.size());
        for (var entry : updates) out.writeByte(entry.index)
            .writeShort(entry.state.length)
            .writeBytes(entry.state);
    }

    public static Map<Integer, SceneAppearance> read(ByteBuf in, List<Actor> actors) {
        if (!in.isReadable()) return Map.of();
        int count = in.readUnsignedByte();
        if (count > actors.size() || in.readableBytes() > MAX_SCENE)
            throw new IllegalArgumentException("Invalid entity appearance batch");
        var result = new HashMap<Integer, SceneAppearance>();
        for (int i = 0; i < count; i++) {
            int index = in.readUnsignedByte();
            int length = in.readUnsignedShort();
            if (index >= actors.size() || length < 2 || length > MAX_STATE || length > in.readableBytes())
                throw new IllegalArgumentException("Invalid entity appearance");
            byte[] data = new byte[length];
            in.readBytes(data);
            if (result.put(
                actors.get(index)
                    .id(),
                new SceneAppearance(index, data)) != null)
                throw new IllegalArgumentException("Repeated entity appearance");
        }
        return result;
    }

    private static WatchableObject localField(List<WatchableObject> known, int index, int id) {
        if (known == null) return null;
        if (index < known.size()) {
            var field = known.get(index);
            if (field.getDataValueId() == id) return field;
        }
        for (var field : known) if (field.getDataValueId() == id) return field;
        return null;
    }

    private static void applyFields(Entity proxy, List<WatchableObject> updates, boolean spawning) {
        var watcher = proxy.getDataWatcher();
        List<WatchableObject> known = watcher.getAllWatched();
        /**
         * Custom watchers may queue Forge's initial metadata until readSpawnData creates module-specific fields.
         */
        var batch = spawning && watcher.getClass() != DataWatcher.class ? new ArrayList<WatchableObject>(updates.size())
            : null;
        for (int i = 0; i < updates.size(); i++) {
            var entry = updates.get(i);
            if (entry == null) continue;
            int id = entry.getDataValueId();
            if (proxy instanceof EntityItem && id == 10
                && (!(entry.getObject() instanceof ItemStack stack) || stack.getItem() == null)) continue;
            var local = localField(known, i, id);
            if (local != null && entry.getObjectType() != local.getObjectType()) continue;
            if (batch != null) batch.add(entry);
            else if (local != null) watcher.updateObject(id, entry.getObject());
        }
        if (batch != null && !batch.isEmpty()) watcher.updateWatchedObjectsFromList(batch);
    }

    /** Apply on the client thread to a detached proxy after the full scene has been constructed. */
    public boolean apply(Entity proxy, boolean initialize) {
        var buffer = new PacketBuffer(Unpooled.wrappedBuffer(state));
        try {
            int flags = buffer.readUnsignedByte();
            var updates = DataWatcher.readWatchedListFromPacketBuffer(buffer);
            boolean spawning = (flags & SPAWN) != 0 && initialize && proxy instanceof IEntityAdditionalSpawnData;
            if (updates != null) applyFields(proxy, updates, spawning);
            if ((flags & EQUIPMENT) != 0) {
                for (int slot = 0; slot < 5; slot++) {
                    ItemStack stack = buffer.readItemStackFromBuffer();
                    if (proxy instanceof EntityLivingBase living
                        && !ItemStack.areItemStacksEqual(stack, living.getEquipmentInSlot(slot)))
                        living.setCurrentItemOrArmor(slot, stack);
                }
            }
            if (updates != null && proxy instanceof Watcher watcher) watcher.ipclassic$refreshAppearance();
            if ((flags & HANGING) != 0 && proxy instanceof EntityHanging hanging) {
                hanging.field_146063_b = buffer.readInt();
                hanging.field_146064_c = buffer.readInt();
                hanging.field_146062_d = buffer.readInt();
                int direction = buffer.readUnsignedByte();
                if ((flags & PAINTING) != 0 && proxy instanceof EntityPainting painting) {
                    int art = buffer.readUnsignedShort();
                    var variants = EnumArt.values();
                    if (art < variants.length) painting.art = variants[art];
                }
                if (direction < 4) hanging.setDirection(direction);
            }
            if (spawning) {
                var extra = (IEntityAdditionalSpawnData) proxy;
                extra.readSpawnData(Unpooled.unreleasableBuffer(buffer.readSlice(buffer.readableBytes())));
                return true;
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            warn(proxy, failure);
        } finally {
            buffer.release();
        }
        return false;
    }
}
