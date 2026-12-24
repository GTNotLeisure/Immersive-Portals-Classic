package dev.immersiveportals.classic.mixins.late;

import java.util.function.BooleanSupplier;

import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.shaderpack.ShadowCullState;
import net.coderbot.iris.shadows.ShadowCompositeRenderer;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.CelestialUniforms;
import net.minecraft.entity.Entity;

import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

@Mixin(value = ShadowRenderer.class, remap = false)
public interface AccessorPortalShadows {

    @Accessor("activeShadowAngle")
    public static float ipclassic$angle() {
        throw new AssertionError();
    }

    @Accessor("activeShadowAngle")
    public static void ipclassic$angle(float angle) {
        throw new AssertionError();
    }

    @Accessor("targets")
    public ShadowRenderTargets ipclassic$targets();

    @Accessor("renderedEntitiesList")
    public ObjectArrayList<Entity> ipclassic$renderedEntities();

    @Accessor("lastGraphShadowAngle")
    public void ipclassic$graphAngle(float angle);

    @Accessor("shadowSearchPending")
    public void ipclassic$searchPending(boolean pending);

    @Accessor("lastRelayNanos")
    public void ipclassic$lastRelay(long nanos);

    @Accessor("packUsesShadowtex1")
    public BooleanSupplier ipclassic$secondDepth();

    @Accessor("compositeRenderer")
    public ShadowCompositeRenderer ipclassic$composite();

    @Accessor("packCullingState")
    public ShadowCullState ipclassic$culling();

    @Accessor("packHasVoxelization")
    public boolean ipclassic$voxelization();

    @Accessor("shouldRenderDH")
    public boolean ipclassic$distantHorizons();

    @Accessor("celestialUniforms")
    public CelestialUniforms ipclassic$celestial();

    @Invoker("setupGlState")
    public void ipclassic$setup(Matrix4f projection);

    @Invoker("restoreGlState")
    public void ipclassic$restore();

    @Invoker("generateMipmaps")
    public void ipclassic$mipmaps();
}
