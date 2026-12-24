package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGameOver;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.PortalMapView;
import journeymap.client.JourneymapClient;
import journeymap.client.task.main.IMainThreadTask;
import journeymap.client.task.main.MappingMonitorTask;
import journeymap.client.ui.fullscreen.Fullscreen;

@Mixin(value = MappingMonitorTask.class, remap = false)
public abstract class MixinPortalMapMonitor {

    @Shadow
    private int lastDimension;

    @WrapMethod(method = "perform")
    private IMainThreadTask ipclassic$monitor(Minecraft client, JourneymapClient map,
        Operation<IMainThreadTask> original) {
        boolean previous = PortalMapView.begin((MappingMonitorTask) (Object) this);
        boolean observed = false;
        try {
            var player = client.thePlayer;
            var screen = client.currentScreen;
            /**
             * A retained screen makes the first native pass record the dimension and return early.
             */
            boolean resume = PortalMapView.resuming() && screen != null
                && !(screen instanceof Fullscreen)
                && !(screen instanceof GuiGameOver)
                && player != null
                && player.isEntityAlive()
                && player.worldObj == client.theWorld
                && player.dimension != lastDimension
                && PortalHandoff.destinationPoint(player.dimension) != null;
            var next = original.call(client, map);
            if (resume && next == (Object) this
                && client.currentScreen == screen
                && client.thePlayer == player
                && lastDimension == player.dimension
                && !map.isMapping()
                && map.isInitialized()
                && JourneymapClient.getCoreProperties().mappingEnabled.get()) next = original.call(client, map);
            if (next == (Object) this) {
                PortalMapView.mapped(client, map, lastDimension);
                observed = true;
            }
            return next;
        } finally {
            if (!observed) PortalMapView.stopped();
            PortalMapView.end(previous);
        }
    }
}
