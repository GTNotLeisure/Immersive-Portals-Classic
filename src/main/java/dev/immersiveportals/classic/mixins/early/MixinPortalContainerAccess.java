package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.util.DamageSource;
import net.minecraftforge.common.ForgeHooks;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(value = ForgeHooks.class, remap = false)
public abstract class MixinPortalContainerAccess {

    @ModifyReturnValue(method = "onLivingDeath", at = @At("RETURN"))
    private static boolean ipclassic$closeOnDeath(boolean canceled, EntityLivingBase entity, DamageSource source) {
        if (!canceled && entity instanceof EntityPlayerMP player) PortalContainerSession.disconnect(player);
        return canceled;
    }

    @WrapMethod(method = "canInteractWith")
    private static boolean ipclassic$validate(EntityPlayer player, Container menu, Operation<Boolean> original) {
        if (player instanceof EntityPlayerMP serverPlayer && menu != player.inventoryContainer)
            return PortalContainerSession.check(serverPlayer, menu, () -> original.call(player, menu));
        if (menu != player.inventoryContainer && player.worldObj.isRemote)
            return PortalMenuView.check(player, menu, () -> original.call(player, menu));
        return original.call(player, menu);
    }
}
