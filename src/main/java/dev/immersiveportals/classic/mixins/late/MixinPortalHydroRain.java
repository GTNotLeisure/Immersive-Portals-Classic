package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sinthoras.hydroenergy.HE;
import com.sinthoras.hydroenergy.blocks.HEHydroDamTileEntity;
import com.sinthoras.hydroenergy.server.HEServer;

import dev.immersiveportals.classic.compat.HydroRain;
import dev.immersiveportals.classic.portal.PortalWeatherPath;

@Mixin(value = HEHydroDamTileEntity.class, remap = false)
public abstract class MixinPortalHydroRain {

    @Shadow
    private int waterId;

    @Unique
    private HydroRain ipclassic$rain;

    @WrapOperation(
        method = "onRunningTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rainfall(World world, Operation<Boolean> original) {
        boolean local = original.call(world);
        if (!(world instanceof WorldServer server) || !PortalWeatherPath.active(world)) {
            ipclassic$rain = null;
            return local;
        }
        if (ipclassic$rain == null) ipclassic$rain = new HydroRain();
        var dams = ((AccessorPortalHydroServer) HEServer.instance).ipclassic$dams();
        return ipclassic$rain.sample(server, dams[waterId], HE.waterBlocks[waterId], local);
    }

    @ModifyExpressionValue(
        method = "onRunningTick",
        at = @At(value = "INVOKE", target = "Lcom/sinthoras/hydroenergy/server/HEServer;getRainedOnBlocks(I)I"),
        require = 1)
    private int ipclassic$surface(int total) {
        return ipclassic$rain == null ? total : ipclassic$rain.adjust(total);
    }
}
