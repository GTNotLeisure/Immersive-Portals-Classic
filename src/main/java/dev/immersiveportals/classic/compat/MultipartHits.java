package dev.immersiveportals.classic.compat;

import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;

import codechicken.lib.raytracer.ExtendedMOP;
import codechicken.microblock.ItemMicroPart;
import codechicken.multipart.TItemMultiPart;
import codechicken.multipart.TileMultipart;
import cpw.mods.fml.common.Optional;
import scala.Tuple2;

public class MultipartHits {

    private MultipartHits() {}

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    public static boolean host(TileEntity tile) {
        return tile instanceof TileMultipart;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    public static boolean placement(Item item) {
        return item instanceof TItemMultiPart || item instanceof ItemMicroPart;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    public static Object component(TileEntity tile, MovingObjectPosition hit) {
        if (!(tile instanceof TileMultipart host)) return null;
        int index = index(hit);
        if (index < 0) return null;
        var parts = host.jPartList();
        return index < parts.size() ? parts.get(index) : null;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    public static boolean contains(TileEntity tile, Object component) {
        if (tile instanceof TileMultipart host) {
            for (var part : host.jPartList()) if (part == component) return true;
        }
        return false;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    public static int part(MovingObjectPosition hit) {
        int index = index(hit);
        return index < 0 ? hit.subHit : (index + 1) << 24 | hit.subHit & 0x00ffffff;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private static int index(MovingObjectPosition hit) {
        return hit instanceof ExtendedMOP extended && extended.data instanceof Tuple2<?, ?>pair
            && pair._1() instanceof Integer index
            && index >= 0
            && index < 250 ? index : -1;
    }
}
