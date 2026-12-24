package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.sinthoras.hydroenergy.server.HEDam;
import com.sinthoras.hydroenergy.server.HEServer;

@Mixin(value = HEServer.class, remap = false)
public interface AccessorPortalHydroServer {

    @Accessor("dams")
    HEDam[] ipclassic$dams();
}
