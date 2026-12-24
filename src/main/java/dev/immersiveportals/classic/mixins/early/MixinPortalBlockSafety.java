package dev.immersiveportals.classic.mixins.early;

import java.util.function.Consumer;

import net.minecraft.block.Block;
import net.minecraftforge.event.world.WorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;

@Mixin(value = ClientProxy.class, remap = false)
public abstract class MixinPortalBlockSafety {

    /*
     * Angelica caches safety by render type and fills misses on demand. Keep the per-world task providers intact.
     */
    @WrapWithCondition(
        method = "worldLoad(Lnet/minecraftforge/event/world/WorldEvent$Load;)V",
        slice = @Slice(
            from = @At(
                value = "INVOKE",
                target = "Lcpw/mods/fml/common/registry/FMLControlledNamespacedRegistry;typeSafeIterable()Ljava/lang/Iterable;")),
        at = @At(value = "INVOKE", target = "Ljava/lang/Iterable;forEach(Ljava/util/function/Consumer;)V", ordinal = 0),
        require = 0)
    private boolean ipclassic$warmBlockSafety(Iterable<Block> blocks, Consumer<? super Block> warmup,
        WorldEvent.Load event) {
        return !Mods.angelicaRenderer() || !PortalHandoff.reusesRegistries(event.world);
    }
}
