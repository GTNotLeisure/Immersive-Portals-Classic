package dev.immersiveportals.classic.mixins.early;

import net.minecraftforge.client.ForgeHooksClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ForgeHooksClient.class, remap = false)
public interface AccessorWorldRenderPass {

    @Accessor("worldRenderPass")
    public static void ipclassic$setWorldRenderPass(int pass) {
        throw new AssertionError();
    }
}
