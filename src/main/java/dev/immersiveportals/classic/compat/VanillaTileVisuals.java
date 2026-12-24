package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.world.World;

import dev.immersiveportals.classic.api.PortalTileVisuals;
import dev.immersiveportals.classic.api.PortalTileVisuals.Adapter;
import dev.immersiveportals.classic.mixins.early.AccessorPortalPiston;

public class VanillaTileVisuals {

    private VanillaTileVisuals() {}

    public static void register() {
        PortalTileVisuals.register("ipclassic:chest", TileEntityChest.class, new Chest());
        PortalTileVisuals.register("ipclassic:ender_chest", TileEntityEnderChest.class, new EnderChest());
        PortalTileVisuals.register("ipclassic:piston", TileEntityPiston.class, new Piston());
    }

    private static NBTTagCompound lid(boolean open) {
        var data = new NBTTagCompound();
        data.setBoolean("open", open);
        return data;
    }

    private static float advance(float angle, int users) {
        return users > 0 ? Math.min(1, angle + .1F) : Math.max(0, angle - .1F);
    }

    private static S24PacketBlockAction lidAction(TileEntity tile, Block block, int users, float previous,
        float current) {
        if (users < 0 || users == 0 && previous <= 0 && current <= 0) return null;
        return new S24PacketBlockAction(tile.xCoord, tile.yCoord, tile.zCoord, block, 1, Math.min(255, users));
    }

    private static class Chest implements Adapter<TileEntityChest> {

        @Override
        public TileEntity create(World view, Block block, int metadata, NBTTagCompound data) {
            var tile = Adapter.super.create(view, block, metadata, data);
            if (tile instanceof TileEntityChest chest && !chest.hasWorldObj() && data.getBoolean("open"))
                chest.prevLidAngle = chest.lidAngle = 1;
            return tile;
        }

        @Override
        public S24PacketBlockAction initialBlockEvent(TileEntityChest server) {
            var block = server.getBlockType();
            return block == Blocks.chest || block == Blocks.trapped_chest
                ? lidAction(server, block, server.numPlayersUsing, server.prevLidAngle, server.lidAngle)
                : null;
        }

        @Override
        public boolean initializeAnimation(TileEntityChest live, TileEntityChest preview, int event, int value) {
            if (event != 1 || live.numPlayersUsing != value) return false;
            if (live.lidAngle != 0 || live.prevLidAngle != 0) return true;
            if (preview != null && (preview.lidAngle > 0 || preview.prevLidAngle > 0)) {
                live.lidAngle = preview.lidAngle;
                live.prevLidAngle = preview.prevLidAngle;
            } else if (value > 0) live.prevLidAngle = live.lidAngle = 1;
            return true;
        }

        @Override
        public NBTTagCompound describe(TileEntityChest server) {
            return lid(server.numPlayersUsing > 0);
        }

        @Override
        public void apply(TileEntityChest display, NBTTagCompound data) {
            display.numPlayersUsing = data.getBoolean("open") ? 1 : 0;
        }

        @Override
        public boolean reusable() {
            return true;
        }

        @Override
        public boolean animate(TileEntityChest display) {
            display.prevLidAngle = display.lidAngle;
            display.lidAngle = advance(display.lidAngle, display.numPlayersUsing);
            return display.lidAngle != display.prevLidAngle;
        }
    }

    private static class EnderChest implements Adapter<TileEntityEnderChest> {

        @Override
        public TileEntity create(World view, Block block, int metadata, NBTTagCompound data) {
            var tile = Adapter.super.create(view, block, metadata, data);
            if (tile instanceof TileEntityEnderChest chest && !chest.hasWorldObj() && data.getBoolean("open"))
                chest.field_145975_i = chest.field_145972_a = 1;
            return tile;
        }

        @Override
        public S24PacketBlockAction initialBlockEvent(TileEntityEnderChest server) {
            return server.getBlockType() == Blocks.ender_chest ? lidAction(
                server,
                Blocks.ender_chest,
                server.field_145973_j,
                server.field_145975_i,
                server.field_145972_a) : null;
        }

        @Override
        public boolean initializeAnimation(TileEntityEnderChest live, TileEntityEnderChest preview, int event,
            int value) {
            if (event != 1 || live.field_145973_j != value) return false;
            if (live.field_145972_a != 0 || live.field_145975_i != 0) return true;
            if (preview != null && (preview.field_145972_a > 0 || preview.field_145975_i > 0)) {
                live.field_145972_a = preview.field_145972_a;
                live.field_145975_i = preview.field_145975_i;
            } else if (value > 0) live.field_145975_i = live.field_145972_a = 1;
            return true;
        }

        @Override
        public NBTTagCompound describe(TileEntityEnderChest server) {
            return lid(server.field_145973_j > 0);
        }

        @Override
        public void apply(TileEntityEnderChest display, NBTTagCompound data) {
            display.field_145973_j = data.getBoolean("open") ? 1 : 0;
        }

        @Override
        public boolean reusable() {
            return true;
        }

        @Override
        public boolean animate(TileEntityEnderChest display) {
            display.field_145975_i = display.field_145972_a;
            display.field_145972_a = advance(display.field_145972_a, display.field_145973_j);
            return display.field_145972_a != display.field_145975_i;
        }
    }

    private static class Piston implements Adapter<TileEntityPiston> {

        @Override
        public NBTTagCompound describe(TileEntityPiston server) {
            var stored = server.getStoredBlockID();
            if (stored == null || stored == Blocks.air || !(server instanceof AccessorPortalPiston state)) return null;
            var data = new NBTTagCompound();
            data.setInteger("block", Block.getIdFromBlock(stored));
            data.setInteger("metadata", server.getBlockMetadata());
            data.setInteger("facing", server.getPistonOrientation());
            data.setBoolean("extending", server.isExtending());
            data.setBoolean("head", state.ipclassic$head());
            data.setFloat("previous", server.func_145860_a(0));
            data.setFloat("progress", server.func_145860_a(1));
            return data;
        }

        @Override
        public TileEntity create(World view, Block block, int metadata, NBTTagCompound data) {
            if (block != Blocks.piston_extension) return null;
            var stored = Block.getBlockById(data.getInteger("block"));
            int facing = data.getInteger("facing"), value = data.getInteger("metadata");
            if (stored == null || stored == Blocks.air || facing < 0 || facing >= 6 || value < 0 || value > 65535)
                return null;
            return new TileEntityPiston(stored, value, facing, data.getBoolean("extending"), data.getBoolean("head"));
        }

        @Override
        public void apply(TileEntityPiston display, NBTTagCompound data) {
            float previous = data.getFloat("previous"), progress = data.getFloat("progress");
            if (!(previous >= 0 && previous <= progress && progress <= 1))
                throw new IllegalArgumentException("Invalid piston progress");
            var state = (AccessorPortalPiston) display;
            state.ipclassic$previous(previous);
            state.ipclassic$progress(progress);
        }

        @Override
        public boolean animate(TileEntityPiston display) {
            var state = (AccessorPortalPiston) display;
            float progress = display.func_145860_a(1);
            state.ipclassic$previous(progress);
            state.ipclassic$progress(Math.min(1, progress + .5F));
            return progress < 1;
        }
    }
}
