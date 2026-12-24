package dev.immersiveportals.classic.mixins.early;

import java.util.UUID;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Entity.class)
public interface AccessorPortalMenuIdentity {

    @Accessor("entityUniqueID")
    void ipclassic$menuIdentity(UUID owner);
}
