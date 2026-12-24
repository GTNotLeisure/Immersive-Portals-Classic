package dev.immersiveportals.classic.mixins.late;

import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.compat.RailTankRain;
import dev.immersiveportals.classic.config.PortalConfig;

@Pseudo
@Mixin(targets = "tterrag.wailaplugins.plugins.WaterTankRateCalculator", remap = false)
public abstract class MixinPortalRailTankRate {

    @Shadow
    private World world;
    @Shadow
    private int x;
    @Shadow
    private int y;
    @Shadow
    private int z;
    @Shadow
    private float rate;
    @Shadow
    private float humidityRate;
    @Shadow
    private float insideRate;
    @Shadow
    private float snowingOrRainingRate;
    @Shadow
    @Final
    private float BASE_HUMIDITY_RATE;
    @Shadow
    @Final
    private float INSIDE_RATE;
    @Shadow
    @Final
    private float SNOW_RATE;
    @Shadow
    @Final
    private float RAIN_RATE;

    @Inject(method = "init", at = @At("HEAD"), cancellable = true, require = 1)
    private void ipclassic$rate(CallbackInfoReturnable<Object> result) {
        if (!PortalConfig.weatherThroughPortals || !PortalConfig.useThroughPortals) return;
        var sample = RailTankRain.sample(world, x, y, z);
        boolean nether = world.provider.dimensionId == -1;
        if (sample == null && !nether) return;
        humidityRate = sample == null ? 0 : BASE_HUMIDITY_RATE * sample.humidity();
        insideRate = sample != null && sample.outside() ? 1 : INSIDE_RATE;
        boolean wet = sample != null && sample.wet();
        snowingOrRainingRate = wet ? sample.snow() ? SNOW_RATE : RAIN_RATE : 1;
        rate = nether && !wet ? 0
            : Math.max(1, MathHelper.floor_float(humidityRate * insideRate * snowingOrRainingRate));
        result.setReturnValue(this);
    }
}
