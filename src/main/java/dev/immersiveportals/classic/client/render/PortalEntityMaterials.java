package dev.immersiveportals.classic.client.render;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.EntityIdHelper.EntityIdentity;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.compat.Mods;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

public class PortalEntityMaterials {

    private static final Map<RemoteBlocks, PortalEntityMaterials> WORLDS = new WeakHashMap<>();
    private static final Set<Class<?>> WARNED = new HashSet<>();

    private final Int2IntOpenHashMap materials = new Int2IntOpenHashMap();
    private Object ids;
    private Object rules;
    private long revision;

    private PortalEntityMaterials() {
        materials.defaultReturnValue(Integer.MIN_VALUE);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static int resolve(RemoteBlocks world, Entity entity, NamespacedId name) {
        // A renderer can create temporary child entities with IDs that belong to another actor.
        int id = entity.getEntityId();
        if (world.getEntityByID(id) != entity) return material(entity, name);
        var cache = WORLDS.computeIfAbsent(world, ignored -> new PortalEntityMaterials());
        var settings = BlockRenderingSettings.INSTANCE;
        long revision = world.actors()
            .revision();
        if (revision != cache.revision || settings.getEntityIds() != cache.ids
            || settings.getEntityNbtMap() != cache.rules) {
            cache.materials.clear();
            cache.revision = revision;
            cache.ids = settings.getEntityIds();
            cache.rules = settings.getEntityNbtMap();
        }
        int value = cache.materials.get(id);
        if (value != Integer.MIN_VALUE) return value;
        value = material(entity, name);
        cache.materials.put(id, value);
        return value;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int material(Entity entity, NamespacedId name) {
        // Resolve immediately. Keeping only the integer avoids retaining item tags or the snapshot world.
        var data = new NBTTagCompound();
        try {
            entity.writeToNBT(data);
        } catch (RuntimeException | LinkageError failure) {
            if (WARNED.add(entity.getClass())) ImmersivePortals.LOG.warn(
                "Using the default portal material for {}",
                entity.getClass()
                    .getName(),
                failure);
            data = null;
        }
        return new EntityIdentity(
            entity.getClass(),
            name,
            entity instanceof EntityPlayer && entity == Minecraft.getMinecraft().renderViewEntity,
            entity instanceof EntityZombie zombie && zombie.isConverting(),
            data).resolve();
    }

    public static void clear() {
        WORLDS.clear();
        WARNED.clear();
    }
}
