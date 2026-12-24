package dev.immersiveportals.classic.mixins.late;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.cleanroommc.modularui.value.sync.PanelSyncManager;

@Mixin(value = PanelSyncManager.class, remap = false)
public interface AccessorPortalMachinePanel {

    @Accessor("syncHandlers")
    Map<String, ?> ipclassic$handlers();

    @Accessor("syncedActions")
    Map<String, ?> ipclassic$actions();
}
