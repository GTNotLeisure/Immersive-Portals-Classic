package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;

@Mixin(ModelBiped.class)
public abstract class MixinPortalLauncherPose {

    @Shadow
    public ModelRenderer bipedRightArm;

    @Shadow
    public ModelRenderer bipedHead;

    @Inject(method = "setRotationAngles", at = @At("RETURN"))
    private void ipclassic$aim(float stride, float movement, float age, float yaw, float pitch, float scale,
        Entity entity, CallbackInfo info) {
        if (!(entity instanceof EntityPlayer player) || player.fishEntity != null || player.isPlayerSleeping()) return;
        var tool = DoorTool.held(player);
        if (tool == null || tool.kind() != Kind.LAUNCHER) return;
        bipedRightArm.rotateAngleX = bipedHead.rotateAngleX - 1.53F + MathHelper.sin(age * .067F) * .025F;
        bipedRightArm.rotateAngleY = bipedHead.rotateAngleY - .15F;
        bipedRightArm.rotateAngleZ = .04F + MathHelper.cos(age * .09F) * .03F;
    }
}
