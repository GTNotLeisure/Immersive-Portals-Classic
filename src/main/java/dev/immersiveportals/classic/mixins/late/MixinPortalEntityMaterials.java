package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.EntityIdHelper;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.render.PortalEntityMaterials;

@Mixin(value = EntityIdHelper.class, remap = false)
public abstract class MixinPortalEntityMaterials {

    // Angelica has already checked that this entity type has a conditional NBT rule.
    @Inject(
        method = "getEntityId",
        at = @At(
            value = "FIELD",
            target = "Lnet/coderbot/iris/uniforms/EntityIdHelper;entityNbtCache:Lit/unimi/dsi/fastutil/ints/Int2LongLinkedOpenHashMap;",
            ordinal = 0),
        cancellable = true)
    private static void ipclassic$snapshotMaterial(Entity entity, CallbackInfoReturnable<Integer> result,
        @Local NamespacedId name) {
        if (entity.worldObj instanceof RemoteBlocks world) {
            result.setReturnValue(PortalEntityMaterials.resolve(world, entity, name));
        }
    }
}
