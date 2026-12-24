package dev.immersiveportals.classic.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalBlastEffects {

    private PortalBlastEffects() {}

    public static void receive(int viewer, int dimension, Vec3D center, boolean huge, boolean sound) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null || mc.thePlayer.dimension != viewer) return;
        var world = ClientPortals.terrain()
            .loadedWorld(
                mc,
                dimension,
                MathHelper.floor_double(center.x()),
                MathHelper.floor_double(center.y()),
                MathHelper.floor_double(center.z()));
        if (world == null) return;
        if (sound) {
            var point = SceneEffects.sound(mc, dimension, center, 64);
            if (point != null) {
                float pitch = (1 + (world.rand.nextFloat() - world.rand.nextFloat()) * .2F) * .7F;
                mc.theWorld.playSound(point.x(), point.y(), point.z(), "random.explode", 4, pitch, false);
            }
        }
        if (SceneEffects.visible(dimension, center, 96)) SceneEffects
            .spawn(world, huge ? "hugeexplosion" : "largeexplode", center.x(), center.y(), center.z(), 1, 0, 0);
    }
}
