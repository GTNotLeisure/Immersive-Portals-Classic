package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import buildcraft.transport.Gate;
import dev.immersiveportals.classic.compat.BuildCraftPipeMenu;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(value = Gate.class, remap = false)
public abstract class MixinPortalBuildCraftGate {

    @WrapOperation(
        method = "openGui",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/player/EntityPlayer;openGui(Ljava/lang/Object;ILnet/minecraft/world/World;III)V"))
    private void ipclassic$gateSide(EntityPlayer player, Object mod, int gui, World world, int x, int y, int z,
        Operation<Void> original) {
        if (player instanceof EntityPlayerMP server && PortalInteraction.remote(server))
            BuildCraftPipeMenu.open((Gate) (Object) this, () -> original.call(player, mod, gui, world, x, y, z));
        else original.call(player, mod, gui, world, x, y, z);
    }
}
