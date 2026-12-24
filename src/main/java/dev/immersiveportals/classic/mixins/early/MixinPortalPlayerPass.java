package dev.immersiveportals.classic.mixins.early;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalActorSlice;
import dev.immersiveportals.classic.client.render.PortalPlayerPass;

@Mixin(RenderGlobal.class)
public abstract class MixinPortalPlayerPass {

    @Shadow
    private Minecraft mc;

    @Shadow
    private WorldClient theWorld;

    /*
     * A landing column may not have added the viewer to its tick list yet.
     */
    @ModifyExpressionValue(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;getLoadedEntityList()Ljava/util/List;"),
        require = 0)
    private List<Entity> ipclassic$includeViewer(List<Entity> loaded, EntityLivingBase viewer) {
        if (theWorld != mc.theWorld || !PortalPlayerPass.handingOff(viewer)) return loaded;
        int id = viewer.getEntityId();
        boolean seen = false;
        ArrayList<Entity> frame = null;
        for (int i = 0; i < loaded.size(); i++) {
            var entity = loaded.get(i);
            if (entity.getEntityId() != id) {
                if (frame != null) frame.add(entity);
                continue;
            }
            if (frame == null && (seen || entity != viewer)) {
                frame = new ArrayList<>(loaded.size());
                frame.addAll(loaded.subList(0, i));
            }
            if (!seen && frame != null) frame.add(viewer);
            seen = true;
        }
        if (seen) return frame == null ? loaded : frame;
        frame = new ArrayList<>(loaded.size() + 1);
        frame.addAll(loaded);
        frame.add(viewer);
        return frame;
    }

    /*
     * The interpolated or tilted model can enter the frustum before its tick-end collision box.
     */
    @WrapOperation(
        method = "renderEntities",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/Entity;boundingBox:Lnet/minecraft/util/AxisAlignedBB;",
            ordinal = 0),
        require = 0)
    private AxisAlignedBB ipclassic$viewerBounds(Entity entity, Operation<AxisAlignedBB> original,
        EntityLivingBase viewer, ICamera camera, float partial) {
        var box = original.call(entity);
        return theWorld == mc.theWorld && box != null ? ipclassic$bounds(entity, box, partial) : box;
    }

    @Unique
    private static AxisAlignedBB ipclassic$bounds(Entity entity, AxisAlignedBB box, float partial) {
        var body = PortalActorSlice.visibleBody(entity, partial);
        if (body == null) return box;
        return AxisAlignedBB.getBoundingBox(
            Math.min(box.minX, body.minX()),
            Math.min(box.minY, body.minY()),
            Math.min(box.minZ, body.minZ()),
            Math.max(box.maxX, body.maxX()),
            Math.max(box.maxY, body.maxY()),
            Math.max(box.maxZ, body.maxZ()));
    }

    /*
     * Use the normal player dispatcher when vanilla skips the entity loop.
     */
    @Inject(
        method = "renderEntities",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;renderEntitiesStartupCounter:I",
            opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$startupViewer(EntityLivingBase viewer, ICamera frustum, float partial, CallbackInfo ci) {
        if (theWorld != mc.theWorld || !PortalPlayerPass.handingOff(viewer)
            || !viewer.shouldRenderInPass(0)
            || !viewer.ignoreFrustumCheck
                && !frustum.isBoundingBoxInFrustum(ipclassic$bounds(viewer, viewer.boundingBox, partial))
            || !theWorld.blockExists(MathHelper.floor_double(viewer.posX), 0, MathHelper.floor_double(viewer.posZ)))
            return;
        double x = viewer.prevPosX + (viewer.posX - viewer.prevPosX) * partial;
        double y = viewer.prevPosY + (viewer.posY - viewer.prevPosY) * partial;
        double z = viewer.prevPosZ + (viewer.posZ - viewer.prevPosZ) * partial;
        if (!viewer.isInRangeToRender3d(x, y, z)) return;
        var manager = RenderManager.instance;
        manager.cacheActiveRenderInfo(
            theWorld,
            mc.getTextureManager(),
            mc.fontRenderer,
            viewer,
            mc.pointedEntity,
            mc.gameSettings,
            partial);
        RenderManager.renderPosX = manager.viewerPosX;
        RenderManager.renderPosY = manager.viewerPosY;
        RenderManager.renderPosZ = manager.viewerPosZ;
        mc.entityRenderer.enableLightmap(partial);
        try {
            manager.renderEntitySimple(viewer, partial);
        } finally {
            mc.entityRenderer.disableLightmap(partial);
        }
    }
}
