package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.compat.LegacyTileMenu;

@Mixin(value = ModularUIContainer.class, remap = false)
public abstract class MixinPortalLegacyContainer implements LegacyTileMenu.Native {

    @Unique
    private TileEntity ipclassic$owner;
    @Unique
    private Object ipclassic$device;
    @Unique
    private int ipclassic$session;

    @Override
    public void ipclassic$remember(TileEntity tile) {
        ipclassic$owner = tile;
        ipclassic$device = LegacyTileMenu.identity(tile);
    }

    @Override
    public TileEntity ipclassic$widgetOwner() {
        return ipclassic$owner != null && !ipclassic$owner.isInvalid()
            && ipclassic$device != null
            && LegacyTileMenu.identity(ipclassic$owner) == ipclassic$device ? ipclassic$owner : null;
    }

    @Override
    public int ipclassic$widgetSession() {
        return ipclassic$session;
    }

    @Override
    public void ipclassic$bindWidgets(int session) {
        if (ipclassic$session != 0) return;
        ipclassic$session = session;
        var context = ((ModularUIContainer) (Object) this).getContext();
        if (context.isClient()) LegacyTileMenu.acknowledge(context);
    }

    @Override
    public boolean handleWidget(EntityPlayer player, Container menu, int widget, byte[] payload) {
        return menu == (Object) this && ipclassic$session != 0
            && LegacyTileMenu.receiveWidget(player, menu, widget, payload);
    }

    @ModifyReturnValue(method = { "canInteractWith", "func_75145_c" }, at = @At("RETURN"), require = 1)
    private boolean ipclassic$access(boolean allowed, EntityPlayer player) {
        if (!allowed || ipclassic$session == 0 || !(player instanceof EntityPlayerMP)) return allowed;
        var tile = ipclassic$widgetOwner();
        return tile != null && ((ModularUIContainer) (Object) this).getContext()
            .getPlayer() == player && (!(tile instanceof IInventory inventory) || inventory.isUseableByPlayer(player));
    }
}
