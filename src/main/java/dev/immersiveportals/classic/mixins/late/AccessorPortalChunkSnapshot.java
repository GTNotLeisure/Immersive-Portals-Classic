package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import com.mitchej123.hodgepodge.util.ServerThreadLongHashMap;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

@Mixin(value = ServerThreadLongHashMap.class, remap = false)
public interface AccessorPortalChunkSnapshot {

    @Invoker("getSnapshot")
    Long2ObjectOpenHashMap<Object> ipclassic$prepareSnapshot();
}
