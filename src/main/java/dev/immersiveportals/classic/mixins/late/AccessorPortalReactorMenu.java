package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.brandon3055.draconicevolution.common.container.ContainerReactor;
import com.brandon3055.draconicevolution.common.tileentities.multiblocktiles.reactor.TileReactorCore;

@Mixin(value = ContainerReactor.class, remap = false)
public interface AccessorPortalReactorMenu {

    @Accessor("core")
    TileReactorCore ipclassic$core();

    @Accessor("player")
    EntityPlayer ipclassic$viewer();
}
