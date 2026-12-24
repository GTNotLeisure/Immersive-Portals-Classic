package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.GtRain;
import dev.immersiveportals.classic.portal.PortalWeatherPath;
import gregtech.api.metatileentity.BaseMetaTileEntity;

@Mixin(value = BaseMetaTileEntity.class, remap = false)
public abstract class MixinPortalGTRain {

    /*
     * GT has already checked its machine settings and passed the random exposure roll here.
     */
    @ModifyExpressionValue(
        method = "handleRainExposure",
        at = @At(value = "INVOKE", target = "Lgregtech/api/metatileentity/BaseMetaTileEntity;isRainPossible()Z"),
        require = 1)
    private boolean ipclassic$climate(boolean possible, @Share("ipclassic$rain") LocalRef<GtRain> weather) {
        var sample = GtRain.sample((BaseMetaTileEntity) (Object) this, possible);
        weather.set(sample);
        return sample == null ? possible : sample.raining() || sample.thundering();
    }

    @ModifyExpressionValue(
        method = "handleRainExposure",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rain(boolean original, @Share("ipclassic$rain") LocalRef<GtRain> weather) {
        var sample = weather.get();
        return sample == null ? original : sample.raining();
    }

    @ModifyExpressionValue(
        method = "handleRainExposure",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isThundering()Z", remap = true),
        require = 1)
    private boolean ipclassic$thunder(boolean original, @Share("ipclassic$rain") LocalRef<GtRain> weather) {
        var sample = weather.get();
        return sample == null ? original : sample.thundering();
    }

    /*
     * The public exposure query also serves addons when the weather is clear.
     */
    @WrapOperation(
        method = "isRainExposed",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getPrecipitationHeight(II)I", remap = true),
        require = 5)
    private int ipclassic$height(World world, int x, int z, Operation<Integer> original) {
        var machine = (BaseMetaTileEntity) (Object) this;
        int y = machine.yCoord + (x == machine.xCoord && z == machine.zCoord ? 1 : 0);
        var path = PortalWeatherPath.trace(world, x, y, z);
        return path == null ? original.call(world, x, z) : path.precipitationHeight();
    }
}
