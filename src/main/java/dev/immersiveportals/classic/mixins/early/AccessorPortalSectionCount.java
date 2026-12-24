package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ExtendedBlockStorage.class)
public interface AccessorPortalSectionCount {

    @Accessor("blockRefCount")
    void ipclassic$blockCount(int count);

    @Accessor("tickRefCount")
    void ipclassic$tickCount(int count);
}
