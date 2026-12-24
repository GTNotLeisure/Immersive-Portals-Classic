package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import cpw.mods.fml.common.network.internal.FMLNetworkHandler;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(value = FMLNetworkHandler.class, remap = false)
public abstract class MixinPortalFmlOpen {

    @Inject(method = "openGui", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$open(EntityPlayer player, Object mod, int gui, World world, int x, int y, int z,
        CallbackInfo callback) {
        if (player instanceof EntityPlayerMP server && PortalTileMenus.intercept(server, mod, gui, world, x, y, z))
            callback.cancel();
    }
}
