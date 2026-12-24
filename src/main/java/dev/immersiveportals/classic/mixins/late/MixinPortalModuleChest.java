package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.net.SceneAppearance;
import vswe.stevescarts.Modules.Storages.Chests.ModuleChest;

@Mixin(value = ModuleChest.class, remap = false)
public abstract class MixinPortalModuleChest implements SceneAppearance.Animator {

    @Shadow
    private float chestAngle;

    @Shadow
    protected abstract boolean hasVisualChest();

    @Shadow
    protected abstract boolean isChestActive();

    @Shadow
    protected abstract float getLidSpeed();

    @Shadow
    protected abstract float chestFullyOpenAngle();

    @Override
    public void ipclassic$animateAppearance() {
        /**
         * The native update also plays sounds and consumes world randomness, so only advance the visual angle.
         */
        if (!hasVisualChest()) return;
        if (isChestActive()) chestAngle = Math.min(chestFullyOpenAngle(), chestAngle + getLidSpeed());
        else if (chestAngle > 0) chestAngle = Math.max(0, chestAngle - getLidSpeed());
    }
}
