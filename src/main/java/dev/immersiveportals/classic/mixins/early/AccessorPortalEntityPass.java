package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderGlobal.class)
public interface AccessorPortalEntityPass {

    @Accessor("theWorld")
    WorldClient ipclassic$entityWorld();

    @Accessor("renderEntitiesStartupCounter")
    int ipclassic$entityDelay();
}
