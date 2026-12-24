package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalEnvironment;
import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(World.class)
public abstract class MixinPortalSky {

    @Shadow
    public boolean isRemote;

    @Unique
    private PortalEnvironment ipclassic$scene() {
        if (!isRemote) return null;
        var scene = PortalShaderView.environment();
        return scene != null && (Object) this == Minecraft.getMinecraft().theWorld ? scene : null;
    }

    @ModifyReturnValue(method = "getCelestialAngle", at = @At("RETURN"))
    private float ipclassic$sky(float original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.angle();
    }

    @ModifyReturnValue(method = "getMoonPhase", at = @At("RETURN"))
    private int ipclassic$moon(int original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.moon();
    }

    @ModifyReturnValue(method = "getWorldTime", at = @At("RETURN"))
    private long ipclassic$time(long original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.time();
    }

    @ModifyReturnValue(method = "getTotalWorldTime", at = @At("RETURN"))
    private long ipclassic$ticks(long original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.ticks();
    }

    @ModifyReturnValue(method = "getRainStrength", at = @At("RETURN"))
    private float ipclassic$rain(float original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.rain();
    }

    @ModifyReturnValue(method = "getSkyColor", at = @At("RETURN"))
    private Vec3 ipclassic$skyColor(Vec3 original) {
        var scene = ipclassic$scene();
        return scene == null ? original : scene.skyColor();
    }
}
