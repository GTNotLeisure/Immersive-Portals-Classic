package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;

import appeng.tile.networking.TileController;
import dev.immersiveportals.classic.compat.MeControllers;

@Mixin(value = TileController.class, remap = false)
public abstract class MixinPortalMeController implements MeControllers.Controller {
}
