package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityTracker;
import net.minecraft.util.IntHashMap;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityTracker.class)
public interface MixinPortalTracker {

    @Accessor("trackedEntityIDs")
    public IntHashMap ipclassic$trackedEntities();
}
