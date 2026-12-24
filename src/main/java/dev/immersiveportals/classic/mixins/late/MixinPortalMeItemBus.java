package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.parts.automation.PartSharedItemBus;
import appeng.util.target.TileTargetCache;
import dev.immersiveportals.classic.compat.MeBusInventory;
import dev.immersiveportals.classic.compat.MeItemBus;

@Mixin(value = PartSharedItemBus.class, remap = false)
public abstract class MixinPortalMeItemBus implements MeItemBus.Port {

    @Shadow
    @Final
    private TileTargetCache targetCache;

    @Shadow
    protected abstract int getAdaptorFlags();

    @Shadow
    private void updateState() {
        throw new AssertionError();
    }

    @Unique
    private MeItemBus ipclassic$link;

    @Unique
    private MeBusInventory ipclassic$inventory;

    @Unique
    private boolean ipclassic$working;

    @Override
    public boolean ipclassic$meLink(MeItemBus previous, MeItemBus next) {
        if (ipclassic$link != previous) return false;
        ipclassic$link = next;
        targetCache.markStale();
        if (!ipclassic$working) updateState();
        return true;
    }

    @ModifyReturnValue(method = "canDoBusWork", at = @At("RETURN"), require = 1)
    private boolean ipclassic$ready(boolean local) {
        return local || ipclassic$link != null;
    }

    @ModifyReturnValue(method = "getTarget", at = @At("RETURN"), require = 1)
    private Object ipclassic$target(Object local) {
        if (ipclassic$inventory != null) return ipclassic$inventory;
        if (local != null || ipclassic$link == null) return local;
        var remote = ipclassic$link.inventory(getAdaptorFlags());
        if (ipclassic$working) ipclassic$inventory = remote;
        return remote;
    }

    /*
     * A burst may query the target again after a callback closed the portal. Keep returning its rejecting adaptor.
     */
    @WrapOperation(
        method = { "onNeighborChanged", "tickingRequest" },
        at = @At(
            value = "INVOKE",
            target = "Lappeng/parts/automation/PartSharedItemBus;doBusWork()Lappeng/api/networking/ticking/TickRateModulation;"),
        require = 2)
    private TickRateModulation ipclassic$work(PartSharedItemBus<?> part, Operation<TickRateModulation> original) {
        if (ipclassic$working) return TickRateModulation.IDLE;
        var link = ipclassic$link;
        if (link == null) return original.call(part);
        ipclassic$working = true;
        try {
            return original.call(part);
        } finally {
            ipclassic$inventory = null;
            ipclassic$working = false;
            if (link != ipclassic$link) updateState();
        }
    }
}
