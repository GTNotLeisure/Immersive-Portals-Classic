package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLiving;
import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalRelations;

@Mixin(EntityLiving.class)
public abstract class MixinPortalLeash implements PortalRelations.LeashState {

    @Shadow
    private NBTTagCompound field_110170_bx;

    @Override
    public void ipclassic$resolveLeash() {
        field_110170_bx = null;
    }

    @Inject(method = { "setLeashedToEntity", "clearLeashed", "recreateLeash" }, at = @At("RETURN"), require = 3)
    private void ipclassic$leashChanged(CallbackInfo callback) {
        PortalRelations.leashChanged((EntityLiving) (Object) this);
    }
}
