package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import crazypants.enderio.conduit.gui.BaseSettingsPanel;
import crazypants.enderio.conduit.gui.ExternalConnectionContainer;
import crazypants.enderio.conduit.gui.GasSettings;
import crazypants.enderio.conduit.gui.LiquidSettings;
import crazypants.enderio.conduit.gui.OCSettings;
import crazypants.enderio.conduit.gui.PowerSettings;
import crazypants.enderio.conduit.gui.RedstoneSettings;
import crazypants.enderio.conduit.gui.item.ExistingItemFilterGui;
import crazypants.enderio.conduit.gui.item.ItemConduitFilterContainer;
import crazypants.enderio.conduit.gui.item.ItemSettings;
import crazypants.enderio.conduit.gui.item.ModItemFilterGui;
import crazypants.enderio.conduit.gui.item.PowerItemFilterGui;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.ConduitMenu;
import dev.immersiveportals.classic.compat.ConduitPackets;

@Mixin(
    value = { BaseSettingsPanel.class, ExternalConnectionContainer.class, GasSettings.class, LiquidSettings.class,
        OCSettings.class, PowerSettings.class, RedstoneSettings.class, ItemSettings.class, ExistingItemFilterGui.class,
        ModItemFilterGui.class, PowerItemFilterGui.class, ItemConduitFilterContainer.class },
    targets = { "crazypants.enderio.conduit.gui.GasSettings$1", "crazypants.enderio.conduit.gui.LiquidSettings$1",
        "crazypants.enderio.conduit.gui.PowerSettings$1", "crazypants.enderio.conduit.gui.item.ItemSettings$1" },
    remap = false)
public abstract class MixinPortalConduitControls {

    @WrapWithCondition(
        method = "*",
        at = @At(
            value = "INVOKE",
            target = "Lcpw/mods/fml/common/network/simpleimpl/SimpleNetworkWrapper;sendToServer(Lcpw/mods/fml/common/network/simpleimpl/IMessage;)V"),
        require = 1)
    private boolean ipclassic$conduit(SimpleNetworkWrapper channel, IMessage message) {
        if (!(PortalTileView.opening() instanceof ConduitMenu) && !PortalTileView.active(ConduitMenu.class))
            return true;
        /*
         * The container sends slot visibility during GUI construction, before it becomes the player's window.
         */
        var menu = (Object) this instanceof ExternalConnectionContainer opening ? opening
            : Minecraft.getMinecraft().thePlayer.openContainer;
        if (menu instanceof ExternalConnectionContainer conduit) ConduitPackets.send(conduit, message);
        return false;
    }
}
