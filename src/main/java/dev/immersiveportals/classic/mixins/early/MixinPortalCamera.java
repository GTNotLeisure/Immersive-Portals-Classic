package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;

import org.lwjgl.opengl.GL11;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalCameraTrace;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.travel.GravityTransition;

@Mixin(EntityRenderer.class)
public abstract class MixinPortalCamera {

    @Shadow
    private float fovModifierHand;

    /**
     * Keep Forge FOV callbacks running while S07 temporarily resets walking and flight attributes.
     */
    @ModifyExpressionValue(
        method = "updateFovModifierHand",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;fovMultiplierTemp:F",
            opcode = Opcodes.GETFIELD),
        require = 0)
    private float ipclassic$holdPreviewFov(float sampled) {
        if (!PortalHandoff.changingDimension()) return sampled;
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        return player != null && client.renderViewEntity == player && PortalHandoff.awaitingPosition(player.dimension)
            ? fovModifierHand
            : sampled;
    }

    @WrapMethod(method = "orientCamera")
    private void ipclassic$orientAfterTravel(float partialTick, Operation<Void> original) {
        Minecraft client = Minecraft.getMinecraft();
        try (var scope = PortalCameraTrace.begin(client, partialTick)) {
            if (scope != null || client.renderViewEntity instanceof GravityTransition.Carrier carrier
                && carrier.ipclassic$getGravity() != null
                && !PortalRenderer.isRenderingPortalView()
                && !PortalCompatibility.renderingShadows()
                && !client.gameSettings.debugCamEnable
                && !client.renderViewEntity.isPlayerSleeping()) {
                float roll = scope == null ? GravityTransition.cameraRoll(client.renderViewEntity, partialTick)
                    : scope.roll();
                if (roll != 0) GL11.glRotatef(client.gameSettings.thirdPersonView == 2 ? -roll : roll, 0, 0, 1);
            }
            original.call(partialTick);
            if (scope != null) scope.orient();
        }
    }
}
