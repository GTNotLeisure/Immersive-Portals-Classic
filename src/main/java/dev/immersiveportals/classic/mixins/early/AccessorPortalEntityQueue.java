package dev.immersiveportals.classic.mixins.early;

import java.util.Set;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(WorldClient.class)
public interface AccessorPortalEntityQueue {

    @Accessor("entitySpawnQueue")
    Set<Entity> ipclassic$pendingSpawns();
}
