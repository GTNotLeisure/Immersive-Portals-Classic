package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;
import crazypants.enderio.GuiHandler;
import crazypants.enderio.conduit.BlockConduitBundle;
import crazypants.enderio.conduit.IConduitBundle;
import crazypants.enderio.conduit.gui.ExternalConnectionContainer;
import crazypants.enderio.conduit.redstone.IInsulatedRedstoneConduit;
import crazypants.enderio.tool.ToolUtil;
import dev.immersiveportals.classic.portal.TileMenuAdapter.Widgets;

public class ConduitMenu extends FmlMenu implements Widgets {

    public static final int SELECT = 1;

    private ConduitMenu(ModContainer mod, int gui, TileEntity tile) {
        super(mod, gui, tile);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static boolean bundle(Block block) {
        return block instanceof BlockConduitBundle;
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static boolean tool(EntityPlayer player, Block block) {
        return bundle(block) && ToolUtil.isToolEquipped(player);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static ConduitMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (!(tile instanceof IConduitBundle)) return null;
        int side = gui - GuiHandler.GUI_ID_EXTERNAL_CONNECTION_BASE;
        if (gui != GuiHandler.GUI_ID_EXTERNAL_CONNECTION_SELECTOR && (side < 0 || side >= 6)) return null;
        return new ConduitMenu(mod, gui, tile);
    }

    @Override
    public Container clientOnlyContainer() {
        return gui == GuiHandler.GUI_ID_EXTERNAL_CONNECTION_SELECTOR ? new Display() : null;
    }

    @Override
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public TileEntity owner(Container menu, EntityPlayer player) {
        if (gui == GuiHandler.GUI_ID_EXTERNAL_CONNECTION_SELECTOR)
            return menu instanceof Display && menu.inventorySlots.isEmpty() ? target : null;
        if (!(menu instanceof ExternalConnectionContainer container) || container.getTileEntity() != target
            || container.getDirection()
                .ordinal() != gui - GuiHandler.GUI_ID_EXTERNAL_CONNECTION_BASE)
            return null;
        return super.owner(menu, player);
    }

    @Override
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        if (gui != GuiHandler.GUI_ID_EXTERNAL_CONNECTION_SELECTOR || tile != target
            || key != SELECT
            || !text.isEmpty()
            || value < 0
            || value >= ForgeDirection.VALID_DIRECTIONS.length) return false;
        var side = ForgeDirection.VALID_DIRECTIONS[value];
        for (var conduit : ((IConduitBundle) tile).getConduits()) {
            boolean available = conduit instanceof IInsulatedRedstoneConduit ? !conduit.getConduitConnections()
                .contains(side) : conduit.containsExternalConnection(side);
            if (!available) continue;
            player.openGui(
                mod().getMod(),
                GuiHandler.GUI_ID_EXTERNAL_CONNECTION_BASE + value,
                tile.getWorldObj(),
                tile.xCoord,
                tile.yCoord,
                tile.zCoord);
            break;
        }
        return false;
    }

    @Override
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public boolean handleWidget(EntityPlayer player, Container menu, int widget, byte[] payload) {
        return gui != GuiHandler.GUI_ID_EXTERNAL_CONNECTION_SELECTOR
            && ConduitPackets.apply(player, menu, widget, payload);
    }
}
