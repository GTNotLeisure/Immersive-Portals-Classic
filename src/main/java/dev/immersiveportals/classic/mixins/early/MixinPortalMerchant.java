package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.IMerchant;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerMerchant;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalEntityMenus;

@Mixin(ContainerMerchant.class)
public abstract class MixinPortalMerchant implements PortalEntityMenus.Binding {

    @Shadow
    private IMerchant theMerchant;

    @Override
    public Entity ipclassic$menuOwner(EntityPlayerMP player) {
        return theMerchant instanceof Entity actor && theMerchant.getCustomer() == player ? actor : null;
    }

    /*
     * Closing the old window must not release a customer who has already taken its place.
     */
    @WrapOperation(
        method = "onContainerClosed",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/IMerchant;setCustomer(Lnet/minecraft/entity/player/EntityPlayer;)V"))
    private void ipclassic$releaseCustomer(IMerchant merchant, EntityPlayer next, Operation<Void> original,
        EntityPlayer player) {
        if (player instanceof EntityPlayerMP server
            && PortalContainerSession.closing(server, (ContainerMerchant) (Object) this)
            && merchant.getCustomer() != player) return;
        original.call(merchant, next);
    }
}
