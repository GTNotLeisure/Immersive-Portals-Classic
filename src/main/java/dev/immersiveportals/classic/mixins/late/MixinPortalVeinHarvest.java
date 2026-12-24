package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.world.BlockEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.science.gtnl.common.item.items.VeinMiningPickaxe;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.compat.VeinHarvest;

@Mixin(value = VeinMiningPickaxe.class, remap = false)
public abstract class MixinPortalVeinHarvest implements PortalHarvest {

    @Shadow
    public boolean isEnable;

    @Shadow
    private EntityPlayerMP harvestingPlayer;

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        return !action.additional() && stack.getItem() == (Object) this
            && !isEnable
            && harvestingPlayer == null
            && VeinHarvest.begin(stack, action);
    }

    @Inject(method = "onHarvestDrops", at = @At("HEAD"))
    private static void ipclassic$collect(BlockEvent.HarvestDropsEvent event, CallbackInfo callback) {
        VeinHarvest.collect(event);
    }
}
