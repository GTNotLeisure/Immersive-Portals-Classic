package dev.immersiveportals.classic.compat;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.storage.StorageName;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.core.sync.AppEngPacketHandlerBase.PacketTypes;
import appeng.util.Platform;
import appeng.util.item.AEFluidStack;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class AePhantomSlots {

    private AePhantomSlots() {}

    @SideOnly(Side.CLIENT)
    public static void send(ByteBuf source) {
        int type = source.readInt();
        if (type != PacketTypes.PACKET_VIRTUAL_SLOT.ordinal() || source.readInt() != StorageName.NONE.ordinal()
            || source.readInt() != 1) return;
        int slot = source.readInt();
        var stack = source.readBoolean() ? Platform.readStackByte(source) : null;
        if (source.isReadable()) return;
        var data = Unpooled.buffer(25, 25);
        try {
            data.writeInt(type)
                .writeInt(slot);
            if (stack == null) data.writeByte(0);
            else if (stack instanceof IAEItemStack item) {
                var sample = item.getItemStack();
                if (sample == null || sample.getItem() == null || sample.hasTagCompound()) return;
                data.writeByte(1)
                    .writeInt(Item.getIdFromItem(sample.getItem()))
                    .writeInt(sample.getItemDamage())
                    .writeLong(item.getStackSize());
            } else if (stack instanceof IAEFluidStack fluid) {
                var sample = fluid.getFluidStack();
                if (sample == null || sample.getFluid() == null || sample.tag != null) return;
                data.writeByte(2)
                    .writeInt(FluidRegistry.getFluidID(sample.getFluid()))
                    .writeInt(0)
                    .writeLong(fluid.getStackSize());
            } else return;
            PortalTileView.sendPacket(data);
        } finally {
            data.release();
        }
    }

    public static IAEStack<?> choice(int kind, ByteBuf data) {
        if (data.readableBytes() != 16) return null;
        int id = data.readInt(), damage = data.readInt();
        long count = data.readLong();
        if (id < 0 || count < 1 || count > Integer.MAX_VALUE) return null;
        if (kind == 1 && damage >= 0 && damage <= Short.MAX_VALUE) {
            var item = Item.getItemById(id);
            if (item != null) return AEItemStack.create(new ItemStack(item, 1, damage))
                .setStackSize(count);
        } else if (kind == 2 && damage == 0) {
            var fluid = FluidRegistry.getFluid(id);
            if (fluid != null) return AEFluidStack.create(new FluidStack(fluid, (int) count));
        }
        return null;
    }
}
