package dev.immersiveportals.classic.mixins.late;

import java.io.File;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.NEIClientConfig;
import codechicken.nei.config.ConfigSet;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.SavedNbt;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(value = ConfigSet.class, remap = false)
public abstract class MixinPortalNeiData {

    @Unique
    private SavedNbt ipclassic$saved;

    /*
     * Let NEI collect all panel and group state before deciding whether its world file needs a rewrite.
     */
    @WrapOperation(
        method = "saveNBT()V",
        at = @At(
            value = "INVOKE",
            target = "Lcodechicken/nei/NEIServerUtils;writeNBT(Lnet/minecraft/nbt/NBTTagCompound;Ljava/io/File;)V"),
        require = 0)
    private void ipclassic$writeWorld(NBTTagCompound tag, File file, Operation<Void> original) {
        if (!PortalConfig.prepareDimensions || !PortalHandoff.changingDimension()
            || (Object) this != NEIClientConfig.world
            || !Minecraft.getMinecraft()
                .func_152345_ab()
            || !(Minecraft.getMinecraft()
                .getNetHandler() instanceof TravelMessage.Receiver receiver)
            || !receiver.ipclassic$seamlessRespawn()) {
            original.call(tag, file);
            return;
        }
        if (ipclassic$saved != null && ipclassic$saved.unchanged(tag, file)) return;
        ipclassic$saved = null;
        original.call(tag, file);
        ipclassic$saved = SavedNbt.capture(file);
    }
}
