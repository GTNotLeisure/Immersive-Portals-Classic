package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.client.SceneActors;
import dev.immersiveportals.classic.client.render.PortalActorSlice;
import dev.immersiveportals.classic.client.render.PortalPlayerPass;
import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(value = CeleritasWorldRenderer.class, remap = false)
public abstract class MixinPortalPlayerVisibility {

    /**
     * A landing section can remain absent from the terrain visibility graph after tracking begins.
     */
    @ModifyExpressionValue(
        method = "isEntityVisible",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizons/angelica/rendering/celeritas/CeleritasWorldRenderer;isBoxVisible(DDDDDD)Z"),
        require = 0)
    private boolean ipclassic$landingSection(boolean visible, Entity entity) {
        if (SceneActors.landingVisible(visible, entity) || PortalPlayerPass.visibleInTerrain(entity)) return true;
        var body = PortalActorSlice.visibleBody(entity, PortalRenderer.partialTicks());
        return body != null && ((CeleritasWorldRenderer) (Object) this)
            .isBoxVisible(body.minX(), body.minY(), body.minZ(), body.maxX(), body.maxY(), body.maxZ());
    }
}
