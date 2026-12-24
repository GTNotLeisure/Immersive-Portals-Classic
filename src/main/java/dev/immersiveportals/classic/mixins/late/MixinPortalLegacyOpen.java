package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.modularui.ModularUI;
import com.gtnewhorizons.modularui.common.builder.UIInfo;

import dev.immersiveportals.classic.compat.LegacyTileMenu;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(value = UIInfo.class, remap = false)
public abstract class MixinPortalLegacyOpen implements LegacyTileMenu.Registered {

    @Shadow
    @Final
    private int id;

    @Override
    public int ipclassic$id() {
        return id;
    }

    /*
     * UIInfo calls FMLNetworkHandler directly. Its packet has no dimension or remote tile identity.
     */
    @Inject(
        method = "open(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/world/World;III)V",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$open(EntityPlayer player, World world, int x, int y, int z, CallbackInfo callback) {
        if (!(player instanceof EntityPlayerMP server) || !PortalInteraction.remote(server)) return;
        callback.cancel();
        var opening = PortalTileMenus.opening();
        boolean matches = opening instanceof LegacyTileMenu legacy ? legacy.nativeUI(this)
            : opening == null && LegacyTileMenu.standard(this);
        if (matches) PortalTileMenus.open(server, ModularUI.INSTANCE, id, world, x, y, z);
    }
}
