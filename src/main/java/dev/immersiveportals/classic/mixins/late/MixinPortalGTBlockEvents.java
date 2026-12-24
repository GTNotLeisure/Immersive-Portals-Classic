package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.server.PortalStreaming;
import gregtech.api.metatileentity.GregTechTileClientEvents;
import gregtech.common.data.GTBlockEventTracker;

@Mixin(value = GTBlockEventTracker.class, remap = false)
public abstract class MixinPortalGTBlockEvents {

    /** This tracker bypasses WorldServer's block event queue and broadcasts only within the native world. */
    @Inject(method = "enqueue", at = @At("RETURN"))
    private static void ipclassic$appearance(World world, int x, int y, int z, byte event, byte value,
        CallbackInfo callback) {
        if (!(world instanceof WorldServer server) || event == GregTechTileClientEvents.DO_SOUND
            || event == GregTechTileClientEvents.START_SOUND_LOOP
            || event == GregTechTileClientEvents.STOP_SOUND_LOOP) return;
        PortalStreaming.tileEvent(server, x, y, z, event, value);
    }
}
