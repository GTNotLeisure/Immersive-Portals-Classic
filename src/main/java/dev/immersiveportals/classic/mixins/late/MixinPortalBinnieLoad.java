package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.event.world.WorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import binnie.core.genetics.ManagerGenetics;
import dev.immersiveportals.classic.client.PortalHandoff;

@Mixin(value = ManagerGenetics.EventHandler.class, remap = false)
public abstract class MixinPortalBinnieLoad {

    /*
     * This listener rebuilds global allele and mutation tables, independent of dimension and player progress.
     */
    @Inject(method = "onWorldLoad", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepGenetics(WorldEvent.Load event, CallbackInfo ci) {
        if (PortalHandoff.reusesRegistries(event.world)) ci.cancel();
    }
}
